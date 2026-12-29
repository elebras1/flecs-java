package io.github.elebras1.flecs;

import io.github.elebras1.flecs.component.Tag;
import io.github.elebras1.flecs.component.Mass;
import io.github.elebras1.flecs.component.Owner;
import io.github.elebras1.flecs.component.Position;
import io.github.elebras1.flecs.component.Velocity;
import io.github.elebras1.flecs.component.Wide;
import io.github.elebras1.flecs.component.Color;
import io.github.elebras1.flecs.component.Convoy;
import io.github.elebras1.flecs.component.ConvoyMutView;
import io.github.elebras1.flecs.component.ConvoyRowView;
import io.github.elebras1.flecs.component.ConvoyView;
import io.github.elebras1.flecs.component.Movement;
import io.github.elebras1.flecs.component.MovementMutView;
import io.github.elebras1.flecs.component.MovementView;
import io.github.elebras1.flecs.component.Palette;
import io.github.elebras1.flecs.component.PaletteMutView;
import io.github.elebras1.flecs.component.PaletteRowView;
import io.github.elebras1.flecs.component.PaletteView;
import io.github.elebras1.flecs.component.WideEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import io.github.elebras1.flecs.component.PositionMutView;
import io.github.elebras1.flecs.component.PositionView;
import io.github.elebras1.flecs.component.VelocityMutView;

class EntityTest {

    private World world;

    @BeforeEach
    void init() {
        this.world = new World();
        this.world.component(Position.class);
        this.world.component(Velocity.class);
        this.world.component(Mass.class);
    }

    @AfterEach
    void tearDown() {
        this.world.close();
    }

    @Test
    void newEntity() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        assertNotNull(entity);
        assertTrue(entity.id() != 0);
    }

    @Test
    void getBuiltinComponent() {
        Entity posEntity = this.world.obtainEntity(this.world.component(Position.class));

        FlecsComponent c = posEntity.get(FlecsComponent.class);
        assertNotNull(c);
        assertEquals(8, c.size());
        assertEquals(4, c.alignment());
    }

    @Test
    void parentComponent() {
        Entity parent = this.world.obtainEntity(this.world.entity());
        Entity child = this.world.obtainEntity(this.world.entity(new FlecsParent(parent.id())));

        FlecsParent p = child.get(FlecsParent.class);
        assertNotNull(p);
        assertEquals(parent.id(), p.value());
    }

    @Test
    void parentStorageView() {
        Entity parent = this.world.obtainEntity(this.world.entity());
        Entity child = this.world.obtainEntity(this.world.entity(new FlecsParent(parent.id())));

        assertEquals(parent.id(), child.parent());

        FlecsParentView view = child.getView(FlecsParent.class);
        assertEquals(parent.id(), view.value());
    }

    @Test
    void wideComponentReflection() {
        this.world.component(Wide.class);
        Wide wide = wide();
        Entity entity = this.world.obtainEntity(this.world.entity("wide")).set(wide);

        assertEquals(wide, entity.get(Wide.class));

        String json = entity.toJson(Wide.class);
        assertNotNull(json);
        for (int i = 0; i < 40; i++) {
            assertTrue(json.contains("\"m" + i + "\":" + i), "missing m" + i + " in " + json);
        }

        Entity restored = this.world.obtainEntity(this.world.entity());
        restored.fromJson(Wide.class, json);
        assertEquals(wide, restored.get(Wide.class));
    }

    @Test
    void entityIdReflection() {
        Entity owner = this.world.obtainEntity(this.world.entity("owner"));
        Entity first = this.world.obtainEntity(this.world.entity("first"));
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Owner(owner.id(), new long[] {first.id(), owner.id()}, 3));

        String json = entity.toJson(Owner.class);
        assertTrue(json.contains("\"value\":\"owner\""), json);
        assertTrue(json.contains("\"previous\":[\"first\", \"owner\"]"), json);
        assertTrue(json.contains("\"count\":3"), json);

        Entity restored = this.world.obtainEntity(this.world.entity());
        restored.fromJson(Owner.class, json);
        Owner value = restored.get(Owner.class);
        assertEquals(owner.id(), value.value());
        assertArrayEquals(new long[] {first.id(), owner.id()}, value.previous());
        assertEquals(3, value.count());
    }

    private static Wide wide() {
        return new Wide(0, 1, 2, 3, 4, 5, 6, 7, 8, 9,
                10, 11, 12, 13, 14, 15, 16, 17, 18, 19,
                20, 21, 22, 23, 24, 25, 26, 27, 28, 29,
                30, 31, 32, 33, 34, 35, 36, 37, 38, 39);
    }

    @Test
    void childOfAndParentStorage() {
        long spaceship = this.world.entity();

        Entity cockpit = this.world.obtainEntity(this.world.entity(spaceship));
        Entity engine = this.world.obtainEntity(this.world.entity(new FlecsParent(spaceship)));

        assertTrue(cockpit.has(Flecs.ChildOf, spaceship));
        assertNull(cockpit.tryGet(FlecsParent.class));
        assertNotNull(engine.get(FlecsParent.class));

        Entity engineering = this.world.obtainEntity(this.world.entity(new FlecsParent(spaceship)));
        assertNotNull(engineering.get(FlecsParent.class));

        engineering.childOf(spaceship);
        assertNull(engineering.tryGet(FlecsParent.class));
        assertTrue(engineering.has(Flecs.ChildOf, spaceship));
    }

    @Test
    void entityForComponentRegistersComponent() {
        try (World localWorld = new World()) {
            long pos = localWorld.entity(Position.class);
            Entity posEntity = localWorld.obtainEntity(pos);

            assertEquals("Position", posEntity.name());
            FlecsComponent c = posEntity.get(FlecsComponent.class);
            assertNotNull(c);
            assertEquals(8, c.size());

            Entity e = localWorld.obtainEntity(localWorld.entity()).add(Position.class);
            e.set(new Position(10, 20));
            assertEquals(10.0f, e.get(Position.class).x());
        }
    }

    @Test
    void newNamed() {
        Entity entity = this.world.obtainEntity(this.world.entity("Foo"));
        assertNotNull(entity);
        assertEquals("Foo", entity.name());
    }

    @Test
    void prefab() {
        long e = this.world.prefab();
        assertTrue(e != 0);
        assertTrue(this.world.obtainEntity(e).has(Flecs.Prefab));
    }

    @Test
    void newAdd() {
        Entity entity = this.world.obtainEntity(this.world.entity()).add(Position.class);
        assertTrue(entity.id() != 0);
        assertTrue(entity.has(Position.class));
    }

    @Test
    void newAdd2() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .add(Position.class)
                .add(Velocity.class);
        assertTrue(entity.has(Position.class));
        assertTrue(entity.has(Velocity.class));
    }

    @Test
    void add() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        entity.add(Position.class);
        assertTrue(entity.has(Position.class));
    }

    @Test
    void add2() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .add(Position.class)
                .add(Velocity.class);
        assertTrue(entity.has(Position.class));
        assertTrue(entity.has(Velocity.class));
    }

    @Test
    void addEntityId() {
        long tag = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).add(tag);
        assertTrue(entity.has(tag));
    }

    @Test
    void addChildOf() {
        long parent = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).childOf(parent);
        assertTrue(entity.has(Flecs.ChildOf, parent));
        assertEquals(parent, entity.parent());
    }

    @Test
    void addInstanceOf() {
        long base = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).isA(base);
        assertTrue(entity.has(Flecs.IsA, base));
    }

    @Test
    void dependsOn() {
        long target = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).dependsOn(target);
        assertTrue(entity.has(Flecs.DependsOn, target));
    }

    @Test
    void dependsOnComponent() {
        Entity entity = this.world.obtainEntity(this.world.entity()).dependsOn(Position.class);
        assertTrue(entity.has(Flecs.DependsOn, this.world.id(Position.class)));
    }

    @Test
    void setAlias() {
        Entity entity = this.world.obtainEntity(this.world.entity("B"));
        entity.setAlias("AliasB");
        assertEquals(entity.id(), this.world.lookup("AliasB"));
    }

    @Test
    void targetFor() {
        long rel = this.world.entity();
        long obj = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).id();
        Entity entity = this.world.obtainEntity(this.world.entity()).add(rel, obj);

        long positionId = this.world.id(Position.class);
        assertEquals(obj, entity.targetFor(rel, positionId));
    }

    @Test
    void targetByClass() {
        Entity obj = this.world.obtainEntity(this.world.entity());
        Entity entity = this.world.obtainEntity(this.world.entity()).add(Mass.class, obj);

        assertEquals(obj.id(), entity.target(Mass.class));
        assertEquals(obj.id(), entity.target(Mass.class, 0));
    }

    @Test
    void addIf() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        assertTrue(entity.addIf(true, Flecs.Prefab));
        assertTrue(entity.has(Flecs.Prefab));
        assertFalse(entity.addIf(false, Flecs.Prefab));
    }

    @Test
    void hasSecondAndOwnsSecond() {
        long rel = this.world.entity();
        long obj = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).add(rel, obj);
        assertTrue(entity.hasSecond(rel, obj));
        assertTrue(entity.ownsSecond(rel, obj));
    }

    @Test
    void remove() {
        Entity entity = this.world.obtainEntity(this.world.entity()).add(Position.class);
        assertTrue(entity.has(Position.class));
        entity.remove(Position.class);
        assertFalse(entity.has(Position.class));
    }

    @Test
    void remove2() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .add(Position.class)
                .add(Velocity.class);
        assertTrue(entity.has(Position.class));
        assertTrue(entity.has(Velocity.class));
        entity.remove(Position.class).remove(Velocity.class);
        assertFalse(entity.has(Position.class));
        assertFalse(entity.has(Velocity.class));
    }

    @Test
    void removeEntityId() {
        long tag = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).add(tag);
        assertTrue(entity.has(tag));
        entity.remove(tag);
        assertFalse(entity.has(tag));
    }

    @Test
    void removeChildOf() {
        long parent = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).childOf(parent);
        assertTrue(entity.has(Flecs.ChildOf, parent));
        entity.remove(Flecs.ChildOf, parent);
        assertFalse(entity.has(Flecs.ChildOf, parent));
    }

    @Test
    void newSet() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        assertTrue(entity.has(Position.class));
        Position p = entity.get(Position.class);
        assertNotNull(p);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());
    }

    @Test
    void set() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        entity.set(new Position(10, 20));
        assertTrue(entity.has(Position.class));
        Position p = entity.get(Position.class);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());
    }

    @Test
    void set2() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2));
        assertTrue(entity.has(Position.class));
        assertTrue(entity.has(Velocity.class));
        Position p = entity.get(Position.class);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());
        Velocity v = entity.get(Velocity.class);
        assertEquals(1.0f, v.x());
        assertEquals(2.0f, v.y());
    }

    @Test
    void getNotFound() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        assertNull(entity.tryGet(Position.class));
    }

    @Test
    void setName() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        assertNull(entity.name());
        entity.name("Foo");
        assertEquals("Foo", entity.name());
    }

    @Test
    void changeName() {
        Entity entity = this.world.obtainEntity(this.world.entity("Foo"));
        entity.name("Bar");
        assertEquals("Bar", entity.name());
    }

    @Test
    void delete() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        assertTrue(entity.isAlive());
        entity.destruct();
        assertFalse(entity.isAlive());
        assertFalse(entity.isValid());
    }

    @Test
    void clear() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        assertTrue(entity.has(Position.class));
        entity.clear();
        assertFalse(entity.has(Position.class));
        assertTrue(entity.isAlive());
    }

    @Test
    void equals() {
        long id = this.world.entity();
        Entity a = this.world.obtainEntity(id);
        Entity b = this.world.obtainEntity(id);
        assertEquals(a, b);
    }

    @Test
    void isAlive() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        assertTrue(entity.isAlive());
        assertTrue(entity.isValid());
        assertFalse(this.world.obtainEntity(100000L).isAlive());
        assertFalse(this.world.obtainEntity(100000L).isValid());
    }

    @Test
    void getTarget() {
        long parent = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).childOf(parent);
        assertEquals(parent, entity.target(Flecs.ChildOf));
        assertEquals(parent, entity.parent());
    }

    @Test
    void getDepth() {
        Entity root = this.world.obtainEntity(this.world.entity());
        Entity mid = this.world.obtainEntity(this.world.entity()).childOf(root);
        Entity leaf = this.world.obtainEntity(this.world.entity()).childOf(mid);
        assertTrue(leaf.depth(Flecs.ChildOf) >= 2);
        assertTrue(mid.depth(Flecs.ChildOf) >= 1);
    }

    @Test
    void owns() {
        long compId = this.world.id(Position.class);
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        assertTrue(entity.owns(Position.class));
        assertTrue(entity.owns(compId));
        assertFalse(entity.owns(Velocity.class));
    }

    @Test
    void cloneWithValues() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        long cloneId = entity.clone(true);
        assertTrue(cloneId != 0);
        Entity clone = this.world.obtainEntity(cloneId);
        assertTrue(clone.has(Position.class));
        Position p = clone.get(Position.class);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());
    }

    @Test
    void newNamedFromScope() {
        Entity parent = this.world.obtainEntity(this.world.entity("Foo"));
        long previousScope = this.world.setScope(parent.id());
        Entity child = this.world.obtainEntity(this.world.entity("Bar"));
        this.world.setScope(previousScope);

        assertEquals("Bar", child.name());
        assertTrue(child.has(Flecs.ChildOf, parent.id()));
        assertEquals(child.id(), this.world.lookup("Foo::Bar"));
    }

    @Test
    void scope() {
        Entity parent = this.world.obtainEntity(this.world.entity("parent"));
        try (ScopedWorld scope = parent.scope()) {
            Entity child = scope.obtainEntity(scope.entity("child"));
            assertNotNull(child);
            assertTrue(child.has(Flecs.ChildOf, parent.id()));
            assertEquals("child", child.name());
        }
    }

    @Test
    void children() {
        Entity parent = this.world.obtainEntity(this.world.entity());
        long c1 = this.world.obtainEntity(this.world.entity()).childOf(parent).id();
        long c2 = this.world.obtainEntity(this.world.entity()).childOf(parent).id();

        List<Long> children = new ArrayList<>();
        parent.children(children::add);
        assertEquals(2, children.size());
        assertTrue(children.contains(c1));
        assertTrue(children.contains(c2));
    }

    @Test
    void lookupChild() {
        Entity parent = this.world.obtainEntity(this.world.entity("parent"));
        try (ScopedWorld scope = parent.scope()) {
            Entity child = scope.obtainEntity(scope.entity("child"));
            long foo = scope.entity("foo");

            assertEquals(0, child.lookup("foo"));

            assertEquals(foo, child.lookup("foo", true));
        }
    }

    @Test
    void getRef() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        Ref<Position> ref = entity.getRef(Position.class);
        assertNotNull(ref);
        assertEquals(entity.id(), ref.entity());
        assertEquals(this.world.id(Position.class), ref.component());
        assertTrue(ref.has());
        Position p = ref.get();
        assertNotNull(p);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());
        ref.destruct();
    }

    @Test
    void table() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        Table table = entity.table();
        assertNotNull(table);
        assertTrue(table.has(Position.class));
        assertEquals(1, table.count());
    }

    @Test
    void type() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2));

        Type type = entity.type();
        assertEquals(2, type.count());
        assertEquals(type.count(), type.array().length);
        assertTrue(type.toString().contains("Position"));
        assertTrue(type.toString().contains("Velocity"));
        assertTrue(type.get(0).id() != 0);
    }

    @Test
    void eachType() {
        long tag1 = this.world.entity();
        long tag2 = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).add(tag1).add(tag2);

        List<Long> ids = new ArrayList<>();
        entity.each(ids::add);
        assertEquals(2, ids.size());
        assertTrue(ids.contains(tag1));
        assertTrue(ids.contains(tag2));
    }

    @Test
    void getFromReadonlyWorld() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        this.world.readonlyBegin();
        Position p = entity.get(Position.class);
        assertNotNull(p);
        assertEquals(10.0f, p.x());
        this.world.readonlyEnd();
    }

    @Test
    void stageEntity() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        World stage = this.world.getStage(0);

        Entity staged = entity.stage(stage);
        staged.add(Position.class);

        assertFalse(entity.has(Position.class));
        stage.merge();
        assertTrue(entity.has(Position.class));
    }

    @Test
    void defaultStageEntity() {
        Entity entity = this.world.obtainEntity(this.world.entity());

        Entity staged = entity.stage();
        staged.add(Position.class);

        assertFalse(entity.has(Position.class));
        this.world.getStage(0).merge();
        assertTrue(entity.has(Position.class));
    }

    @Test
    void eachIncludesDontFragment() {
        long massId = this.world.id(Mass.class);
        this.world.obtainEntity(massId).add(Flecs.DontFragment);

        Entity entity = this.world.obtainEntity(this.world.entity()).add(Mass.class);
        List<Long> ids = new ArrayList<>();
        entity.each(ids::add);

        assertTrue(ids.contains(massId));
    }

    @Test
    void stageFromEntityUsesItsStage() {
        World stage = this.world.getStage(0);
        Entity first = this.world.obtainEntity(this.world.entity()).stage(stage);
        Entity second = this.world.obtainEntity(this.world.entity()).stage(first);

        assertSame(stage, second.world());
        assertSame(stage, second.stage().world());
    }

    @Test
    void stageRejectsReadonlyWorld() {
        Entity entity = this.world.obtainEntity(this.world.entity());

        this.world.readonlyBegin();
        assertThrows(IllegalStateException.class, () -> entity.stage(this.world));
        this.world.readonlyEnd();
    }

    @Test
    void setOnStage() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        World stage = this.world.getStage(0);

        stage.obtainEntity(entity.id()).set(new Position(1, 2));
        assertFalse(entity.has(Position.class));

        stage.merge();
        assertEquals(new Position(1, 2), entity.get(Position.class));
    }

    @Test
    void destructOnStage() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        World stage = this.world.getStage(0);

        stage.obtainEntity(entity.id()).destruct();
        assertTrue(entity.isAlive());

        stage.merge();
        assertFalse(entity.isAlive());
    }

    @Test
    void insertOnStage() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        World stage = this.world.getStage(0);

        stage.obtainEntity(entity.id()).insert(Position.class, Velocity.class, (PositionMutView pos, VelocityMutView vel) -> {
            pos.x(10);
            pos.y(20);
            vel.x(1);
            vel.y(2);
        });

        assertFalse(entity.has(Position.class));
        assertFalse(entity.has(Velocity.class));
        stage.merge();

        assertEquals(new Position(10, 20), entity.get(Position.class));
        assertEquals(new Velocity(1, 2), entity.get(Velocity.class));
    }

    @Test
    void ensure() {
        Entity entity = this.world.obtainEntity(this.world.entity());

        PositionMutView view = entity.ensure(Position.class);
        view.x(7);
        view.y(8);

        Position position = entity.get(Position.class);
        assertEquals(7.0f, position.x());
        assertEquals(8.0f, position.y());
    }

    @Test
    void ensurePair() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        Entity target = this.world.obtainEntity(this.world.entity());

        PositionMutView view = entity.ensure(Position.class, target);
        view.x(9);
        view.y(10);

        Position position = entity.get(Position.class, target.id());
        assertEquals(9.0f, position.x());
        assertEquals(10.0f, position.y());
    }

    @Test
    void insert() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        entity.insert(Position.class, (PositionMutView view) -> {
            view.x(10);
            view.y(20);
        });
        Position p = entity.get(Position.class);
        assertNotNull(p);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());
    }

    @Test
    void getViewReadsComponent() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        PositionView view = entity.getView(Position.class);
        assertNotNull(view);
        assertEquals(10.0f, view.x());
        assertEquals(20.0f, view.y());
        assertFalse(view instanceof ComponentMutView);
        assertNull(entity.tryGetView(Velocity.class));
    }

    @Test
    void getViewWithTarget() {
        long target = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20), target);

        PositionView view = entity.getView(Position.class, target);
        assertNotNull(view);
        assertEquals(10.0f, view.x());
        assertEquals(20.0f, view.y());
        assertFalse(view instanceof ComponentMutView);
        assertNull(entity.tryGetView(Position.class, this.world.entity()));
    }

    @Test
    void insertMultiple() {
        Entity entity = this.world.obtainEntity(this.world.entity());
        entity.insert(Position.class, Velocity.class, (PositionMutView pos, VelocityMutView vel) -> {
            pos.x(10);
            pos.y(20);
            vel.x(1);
            vel.y(2);
        });

        assertTrue(entity.has(Position.class));
        assertTrue(entity.has(Velocity.class));

        Position p = entity.get(Position.class);
        assertNotNull(p);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());

        Velocity v = entity.get(Velocity.class);
        assertNotNull(v);
        assertEquals(1.0f, v.x());
        assertEquals(2.0f, v.y());
    }

    @Test
    void insertOnExistingComponents() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Position(1, 2));

        entity.insert(Position.class, Velocity.class, (PositionMutView pos, VelocityMutView vel) -> {
            pos.x(10);
            pos.y(20);
            vel.x(3);
            vel.y(4);
        });

        Position p = entity.get(Position.class);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());

        Velocity v = entity.get(Velocity.class);
        assertEquals(3.0f, v.x());
        assertEquals(4.0f, v.y());
    }

    @Test
    void setWithTarget() {
        long target = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Mass(10), target);
        assertTrue(entity.has(this.world.id(Mass.class), target));
        Mass m = entity.get(Mass.class, target);
        assertNotNull(m);
        assertEquals(10.0f, m.value());
    }

    @Test
    void hasWildcard() {
        long rel = this.world.entity();
        long obj = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).add(rel, obj);
        assertTrue(entity.has(rel, Flecs.Wildcard));
    }

    @Test
    void enableDisableComponent() {
        this.world.obtainEntity(this.world.id(Position.class)).add(Flecs.CanToggle);
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        assertTrue(entity.enabled(Position.class));
        entity.disable(Position.class);
        assertFalse(entity.enabled(Position.class));
        entity.enable(Position.class);
        assertTrue(entity.enabled(Position.class));
    }

    @Test
    void enableDisableEntity() {
        Entity entity = this.world.obtainEntity(this.world.entity()).add(Position.class);
        Query query = this.world.query().with(Position.class).build();

        AtomicInteger count = new AtomicInteger();
        query.each(entityId -> count.incrementAndGet());
        assertEquals(1, count.get());

        entity.disable();
        count.set(0);
        query.each(entityId -> count.incrementAndGet());
        assertEquals(0, count.get());

        entity.enable();
        count.set(0);
        query.each(entityId -> count.incrementAndGet());
        assertEquals(1, count.get());

    }

    @Test
    void setSymbol() {
        Entity entity = this.world.obtainEntity(this.world.entity("symbol_entity"));
        entity.setSymbol("MySymbol");

        java.lang.foreign.MemorySegment symbolSeg = flecs_h.ecs_get_symbol(this.world.worldSeg(), entity.id());
        assertNotNull(symbolSeg);
        assertEquals("MySymbol", symbolSeg.getString(0));
    }

    @Test
    void toJsonAndFromJson() {
        Entity entity = this.world.obtainEntity(this.world.entity("json_entity")).set(new Position(10, 20));

        String json = entity.toJson();
        assertNotNull(json);
        assertFalse(json.isEmpty());
        assertTrue(json.contains("json_entity"));
        assertTrue(json.contains("Position"));

        Entity restored = this.world.obtainEntity(this.world.entity("json_entity2"));
        restored.fromJson(json);
        assertTrue(restored.has(Position.class));
        Position p = restored.get(Position.class);
        assertNotNull(p);
        assertEquals(10.0f, p.x());
        assertEquals(20.0f, p.y());
    }

    @Test
    void toJsonWithDesc() {
        Entity entity = this.world.obtainEntity(this.world.entity("json_entity")).set(new Position(10, 20));

        String json = entity.toJson(new EntityToJsonDesc()
                .serializeEntityId(true)
                .serializeTypeInfo(true));
        assertNotNull(json);
        assertTrue(json.contains("\"id\""));
        assertTrue(json.contains("json_entity"));

        assertEquals(entity.toJson(), entity.toJson(new EntityToJsonDesc()));
    }

    @Test
    void componentToJsonAndFromJson() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        long positionId = this.world.lookup("Position");

        String json = entity.toJson(positionId);
        assertNotNull(json);
        assertTrue(json.contains("\"x\":10"));
        assertNotNull(entity.toJson(Position.class));

        entity.fromJson(Position.class, "{\"x\": 30.0, \"y\": 40.0}");
        Position p = entity.get(Position.class);
        assertNotNull(p);
        assertEquals(30.0f, p.x());
        assertEquals(40.0f, p.y());

        entity.setJson(Position.class, "{\"x\": 50.0, \"y\": 60.0}");
        p = entity.get(Position.class);
        assertEquals(50.0f, p.x());
        assertEquals(60.0f, p.y());

        Entity created = this.world.obtainEntity(this.world.entity());
        created.setJson(Position.class, "{\"x\": 1.0, \"y\": 2.0}");
        assertNotNull(created.get(Position.class));
    }

    @Test
    void eachRelation() {
        long eats = this.world.entity();
        long apples = this.world.entity();
        long pears = this.world.entity();

        Entity bob = this.world.obtainEntity(this.world.entity());
        bob.add(eats, apples);
        bob.add(eats, pears);

        List<Long> targets = new ArrayList<>();
        bob.each(eats, targets::add);
        assertEquals(2, targets.size());
        assertTrue(targets.contains(apples));
        assertTrue(targets.contains(pears));

        List<Long> ids = new ArrayList<>();
        bob.each(eats, Flecs.Wildcard, ids::add);
        assertEquals(2, ids.size());
    }

    @Test
    void toStringTest() {
        Entity entity = this.world.obtainEntity(this.world.entity("Bob"));

        assertTrue(entity.toString().contains("Bob"));
    }

    @Test
    void emptyRecordHasNoStorage() {
        this.world.component(Tag.class);
        assertEquals(0, this.world.componentRegistry().getComponent(Tag.class).size());
        assertNull(this.world.typeInfo(Tag.class));
    }

    @Test
    void tagAddHasRemove() {
        this.world.component(Tag.class);
        Entity entity = this.world.obtainEntity(this.world.entity()).add(Tag.class);
        assertTrue(entity.has(Tag.class));

        entity.remove(Tag.class);
        assertFalse(entity.has(Tag.class));
    }

    @Test
    void tagDataOperationsAreInvalid() {
        this.world.component(Tag.class);
        long target = this.world.entity();
        Entity entity = this.world.obtainEntity(this.world.entity()).add(Tag.class);

        assertThrows(AssertionError.class, () -> entity.set(new Tag()));
        assertThrows(AssertionError.class, () -> entity.set(new Tag(), target));
        assertThrows(AssertionError.class, () -> entity.ensure(Tag.class));
        assertThrows(AssertionError.class, () -> entity.ensure(Tag.class, target));
        assertThrows(AssertionError.class, () -> entity.get(Tag.class));
        assertThrows(AssertionError.class, () -> entity.tryGet(Tag.class));
        assertThrows(AssertionError.class, () -> entity.tryGet(Tag.class, target));
        assertThrows(AssertionError.class, () -> entity.getView(Tag.class));
        assertThrows(AssertionError.class, () -> entity.tryGetView(Tag.class));
        assertThrows(AssertionError.class, () -> entity.getMutView(Tag.class));
        assertThrows(AssertionError.class, () -> entity.tryGetMutView(Tag.class));
        assertThrows(AssertionError.class, () -> entity.modified(Tag.class));
        assertThrows(AssertionError.class, () -> entity.getRef(Tag.class));
    }

    @Test
    void tagDataOperationsAreInvalidOnStage() {
        this.world.component(Tag.class);
        Entity entity = this.world.getStage(0).obtainEntity(this.world.entity());

        assertThrows(AssertionError.class, () -> entity.set(new Tag()));
    }

    @Test
    void registerAndToEntity() {
        long enumId = this.world.enumeration(Color.class);
        assertTrue(enumId != 0);

        Entity green = this.world.obtainEntity(this.world.toEntity(Color.class, Color.GREEN));
        assertTrue(green.id() != 0);
        assertEquals(this.world.toEntity(Color.class, Color.GREEN), green.id());
    }

    @Test
    void constantToValueRoundTrip() {
        this.world.enumeration(Color.class);

        Entity blue = this.world.obtainEntity(this.world.toEntity(Color.class, Color.BLUE));
        assertEquals(Color.BLUE, blue.toConstant(Color.class));
        assertEquals(Color.GREEN, this.world.obtainEntity(this.world.toEntity(Color.class, Color.GREEN)).toConstant(Color.class));
        assertEquals(Color.RED, this.world.obtainEntity(this.world.toEntity(Color.class, Color.RED)).toConstant(Color.class));
    }

    @Test
    void wideEnumConstants() {
        this.world.enumeration(WideEnum.class);

        for (WideEnum constant : WideEnum.values()) {
            assertEquals(constant, this.world.obtainEntity(this.world.toEntity(WideEnum.class, constant)).toConstant(WideEnum.class));
        }
    }

    @Test
    void entityAddEnumConstant() {
        this.world.enumeration(Color.class);
        long redId = this.world.toEntity(Color.class, Color.RED);

        Entity e = this.world.obtainEntity(this.world.entity()).add(redId);
        assertTrue(e.has(redId));
    }

    @Test
    void worldIdAndEntityWithEnum() {
        long colorId = this.world.id(Color.class);
        assertEquals(colorId, this.world.enumeration(Color.class));

        assertEquals(this.world.toEntity(Color.class, Color.RED), this.world.id(Color.RED));
        assertEquals(this.world.toEntity(Color.class, Color.GREEN), this.world.entity(Color.GREEN));
        assertEquals(Color.BLUE, this.world.obtainEntity(this.world.toEntity(Color.BLUE)).toConstant(Color.class));
    }

    @Test
    void entityGetConstant() {
        long colorId = this.world.id(Color.class);
        Entity e = this.world.obtainEntity(this.world.entity());

        e.add(colorId, this.world.id(Color.RED));
        assertTrue(e.has(Color.RED));
        assertEquals(Color.RED, e.getConstant(Color.class));

        e.add(colorId, this.world.id(Color.GREEN));
        assertTrue(e.has(Color.GREEN));
        assertEquals(Color.GREEN, e.getConstant(Color.class));

        Entity direct = this.world.obtainEntity(this.world.entity()).add(Color.BLUE);
        assertTrue(direct.has(Color.BLUE));
        assertEquals(Color.BLUE, direct.getConstant(Color.class));
        direct.remove(Color.BLUE);
        assertFalse(direct.has(Color.BLUE));

        assertEquals(Color.BLUE, this.world.obtainEntity(this.world.toEntity(Color.BLUE)).getConstant(Color.class));
    }

    @Test
    void componentWithEnumField() {
        this.world.component(Movement.class);
        Movement movement = new Movement(7, Color.BLUE);
        Entity entity = this.world.obtainEntity(this.world.entity("movement")).set(movement);

        assertEquals(movement, entity.get(Movement.class));

        MovementView view = entity.getView(Movement.class);
        assertEquals(7, view.value());
        assertEquals(Color.BLUE, view.color());

        MovementMutView mutView = entity.getMutView(Movement.class);
        mutView.color(Color.RED).value(9);
        assertEquals(new Movement(9, Color.RED), entity.get(Movement.class));

        String json = entity.toJson(Movement.class);
        assertNotNull(json);
        assertTrue(json.contains("\"value\":9"), json);
        assertTrue(json.contains("\"color\":\"RED\""), json);

        Entity restored = this.world.obtainEntity(this.world.entity());
        restored.fromJson(Movement.class, json);
        assertEquals(new Movement(9, Color.RED), restored.get(Movement.class));
    }

    @Test
    void componentWithEnumArrayField() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Palette((byte) 1, new Color[] {Color.BLUE, Color.RED, Color.GREEN}, (short) 5));
        assertArrayEquals(new Color[] {Color.BLUE, Color.RED, Color.GREEN}, entity.get(Palette.class).colors());

        PaletteRowView rowView = new PaletteRowView();
        assertEquals(4, rowView.colorsOffset());
        assertEquals(12, rowView.colorsSize());
        assertEquals(20, rowView.size());

        PaletteView view = entity.getView(Palette.class);
        assertEquals(3, view.colorsLength());
        assertEquals(Color.BLUE, view.colors(0));
        assertEquals(Color.GREEN, view.colors(2));
        assertThrows(AssertionError.class, () -> view.colors(3));

        PaletteMutView mutView = entity.getMutView(Palette.class);
        mutView.colors(1, Color.GREEN).colors(2, Color.BLUE);
        Palette palette = entity.get(Palette.class);
        assertEquals(1, palette.id());
        assertArrayEquals(new Color[] {Color.BLUE, Color.GREEN, Color.BLUE}, palette.colors());
        assertEquals(5, palette.weight());

        String json = entity.toJson(Palette.class);
        assertTrue(json.contains("\"colors\":[\"BLUE\", \"GREEN\", \"BLUE\"]"), json);

        Entity restored = this.world.obtainEntity(this.world.entity());
        restored.fromJson(Palette.class, json);
        assertArrayEquals(palette.colors(), restored.get(Palette.class).colors());
    }

    @Test
    void recordFieldLayout() {
        FlecsComponent component = this.world.obtainEntity(this.world.component(Convoy.class)).get(FlecsComponent.class);
        assertEquals(72, component.size());
        assertEquals(8, component.alignment());

        ConvoyRowView rowView = new ConvoyRowView();
        assertEquals(8, rowView.movementOffset());
        assertEquals(16, rowView.movementSize());
        assertEquals(24, rowView.waypointsOffset());
        assertEquals(16, rowView.waypointsSize());
        assertEquals(40, rowView.ownerOffset());
        assertEquals(32, rowView.ownerSize());
    }

    @Test
    void componentWithRecordField() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(convoy(0, 0));
        assertEquals(new Movement(7, Color.BLUE), entity.get(Convoy.class).movement());

        ConvoyView view = entity.getView(Convoy.class);
        assertEquals(7, view.movement().value());
        assertEquals(Color.BLUE, view.movement().color());

        ConvoyMutView mutView = entity.getMutView(Convoy.class);
        mutView.movement().value(9);
        assertEquals(new Movement(9, Color.BLUE), entity.get(Convoy.class).movement());

        mutView.movement(new Movement(11, Color.GREEN));
        Convoy convoy = entity.get(Convoy.class);
        assertEquals(new Movement(11, Color.GREEN), convoy.movement());
        assertEquals(2, convoy.priority());
        assertArrayEquals(new Position[] {new Position(1, 2), new Position(3, 4)}, convoy.waypoints());
    }

    @Test
    void componentWithRecordArrayField() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(convoy(0, 0));
        assertArrayEquals(new Position[] {new Position(1, 2), new Position(3, 4)}, entity.get(Convoy.class).waypoints());

        ConvoyView view = entity.getView(Convoy.class);
        assertEquals(2, view.waypointsLength());
        PositionView first = view.waypoints(0);
        PositionView second = view.waypoints(1);
        assertEquals(1.0f, first.x());
        assertEquals(3.0f, second.x());
        assertThrows(AssertionError.class, () -> view.waypoints(2));

        ConvoyMutView mutView = entity.getMutView(Convoy.class);
        mutView.waypoints(0).x(10);
        mutView.waypoints(1, new Position(30, 40));
        Convoy convoy = entity.get(Convoy.class);
        assertArrayEquals(new Position[] {new Position(10, 2), new Position(30, 40)}, convoy.waypoints());
        assertEquals(new Movement(7, Color.BLUE), convoy.movement());
        assertEquals(3, convoy.owner().count());
    }

    @Test
    void recordFieldReflection() {
        Entity owner = this.world.obtainEntity(this.world.entity("owner"));
        Entity first = this.world.obtainEntity(this.world.entity("first"));
        Entity entity = this.world.obtainEntity(this.world.entity()).set(convoy(owner.id(), first.id()));

        String json = entity.toJson(Convoy.class);
        assertTrue(json.contains("\"movement\":{\"value\":7, \"color\":\"BLUE\"}"), json);
        assertTrue(json.contains("\"waypoints\":[{\"x\":1, \"y\":2}, {\"x\":3, \"y\":4}]"), json);
        assertTrue(json.contains("\"owner\":{\"value\":\"owner\", \"previous\":[\"first\", \"owner\"], \"count\":3}"), json);

        Entity restored = this.world.obtainEntity(this.world.entity());
        restored.fromJson(Convoy.class, json);
        Convoy convoy = restored.get(Convoy.class);
        assertEquals(2, convoy.priority());
        assertEquals(new Movement(7, Color.BLUE), convoy.movement());
        assertArrayEquals(new Position[] {new Position(1, 2), new Position(3, 4)}, convoy.waypoints());
        assertEquals(owner.id(), convoy.owner().value());
        assertArrayEquals(new long[] {first.id(), owner.id()}, convoy.owner().previous());
        assertEquals(3, convoy.owner().count());
    }

    private static Convoy convoy(long ownerId, long previousOwnerId) {
        return new Convoy((byte) 2,
                new Movement(7, Color.BLUE),
                new Position[] {new Position(1, 2), new Position(3, 4)},
                new Owner(ownerId, new long[] {previousOwnerId, ownerId}, 3));
    }
}
