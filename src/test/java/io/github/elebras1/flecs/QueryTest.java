package io.github.elebras1.flecs;

import io.github.elebras1.flecs.component.MassMutView;
import io.github.elebras1.flecs.component.TagView;
import io.github.elebras1.flecs.component.Tag;
import io.github.elebras1.flecs.callback.ComparatorComponent;
import io.github.elebras1.flecs.component.Convoy;
import io.github.elebras1.flecs.component.ConvoyMutView;
import io.github.elebras1.flecs.component.Mass;
import io.github.elebras1.flecs.component.Movement;
import io.github.elebras1.flecs.component.Owner;
import io.github.elebras1.flecs.internal.ParamRegistry;
import io.github.elebras1.flecs.component.Position;
import io.github.elebras1.flecs.component.Velocity;
import io.github.elebras1.flecs.component.VelocityView;
import io.github.elebras1.flecs.component.VelocityMutView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import io.github.elebras1.flecs.component.PositionMutView;
import io.github.elebras1.flecs.component.PositionView;

class QueryTest {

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
    void termEachComponent() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));
        this.world.obtainEntity(this.world.entity()).set(new Position(5, 6));

        Query query = this.world.query().with(Position.class).build();

        AtomicInteger count = new AtomicInteger();
        query.each(Position.class, (entityId, p) -> count.incrementAndGet());
        assertEquals(3, count.get());

    }

    @Test
    void groupByParentDepth() {
        Entity parent = this.world.obtainEntity(this.world.entity());
        Entity child = this.world.obtainEntity(this.world.entity(new FlecsParent(parent.id())));
        child.set(new Position(1, 2));

        Query query = this.world.queryBuilder(Position.class, FlecsParent.class)
                .groupBy(Flecs.ParentDepth)
                .build();

        AtomicInteger count = new AtomicInteger();
        query.each(Position.class, FlecsParent.class, (position, parentComponent) -> count.incrementAndGet());
        assertEquals(1, count.get());

    }

    @Test
    void termEachId() {
        long foo = this.world.entity();
        this.world.obtainEntity(this.world.entity()).add(foo);
        this.world.obtainEntity(this.world.entity()).add(foo);
        this.world.obtainEntity(this.world.entity()).add(foo);

        Query query = this.world.query().with(foo).build();

        AtomicInteger count = new AtomicInteger();
        query.each(entityId -> count.incrementAndGet());
        assertEquals(3, count.get());

    }

    @Test
    void eachWithIterNoComponents() {
        long tag = this.world.entity();
        this.world.obtainEntity(this.world.entity()).add(tag);
        this.world.obtainEntity(this.world.entity()).add(tag);
        this.world.obtainEntity(this.world.entity()).add(tag);

        Query query = this.world.query().with(tag).build();

        AtomicInteger count = new AtomicInteger();
        List<Long> entities = new ArrayList<>();
        query.each((Iter it, int index) -> {
            entities.add(it.entity(index));
            count.incrementAndGet();
        });
        assertEquals(3, count.get());
        assertEquals(3, entities.stream().distinct().count());

    }

    @Test
    void termEachPair() {
        long rel = this.world.entity();
        long obj = this.world.entity();
        this.world.obtainEntity(this.world.entity()).add(rel, obj);
        this.world.obtainEntity(this.world.entity()).add(rel, obj);

        Query query = this.world.query().with(rel, obj).build();
        assertEquals(2, query.count());
    }

    @Test
    void run() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2));

        Query query = this.world.query().with(Position.class).with(Velocity.class).build();
        query.iter(it -> {
            Field<Position> positions = it.field(Position.class, 0);
            Field<Velocity> velocities = it.field(Velocity.class, 1);
            for (int i = 0; i < it.count(); i++) {
                Position p = positions.get(i);
                Velocity v = velocities.get(i);
                positions.set(i, new Position(p.x() + v.x(), p.y() + v.y()));
            }
        });

        Position p = entity.get(Position.class);
        assertNotNull(p);
        assertEquals(11.0f, p.x());
        assertEquals(22.0f, p.y());

    }

    @Test
    void eachWithEntity() {
        Entity e1 = this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        Entity e2 = this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));

        Query query = this.world.query().with(Position.class).build();

        Map<Long, Float> positions = new HashMap<>();
        query.each(Position.class, (entityId, p) -> positions.put(entityId, p.x()));
        assertEquals(2, positions.size());
        assertEquals(1.0f, positions.get(e1.id()));
        assertEquals(3.0f, positions.get(e2.id()));

    }

    @Test
    void countAndFirst() {
        long e1 = this.world.obtainEntity(this.world.entity()).set(new Position(1, 0)).id();
        this.world.obtainEntity(this.world.entity()).set(new Position(2, 0));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 0));

        Query query = this.world.query().with(Position.class).build();
        assertEquals(3, query.count());
        assertEquals(e1, query.first());

        long[] entities = query.entities();
        assertEquals(3, entities.length);

    }

    @Test
    void find() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        long e2 = this.world.obtainEntity(this.world.entity()).set(new Position(20, 30)).id();

        Query query = this.world.query().with(Position.class).build();

        long found = query.find(Position.class, p -> p.x() == 20);
        assertEquals(e2, found);

        long notFound = query.find(Position.class, p -> p.x() == 30);
        assertEquals(0, notFound);

    }

    @Test
    void findWithEntity() {
        this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20)).set(new Velocity(20, 30));
        long e2 = this.world.obtainEntity(this.world.entity())
                .set(new Position(20, 30)).set(new Velocity(20, 30)).id();

        Query query = this.world.query().with(Position.class).build();

        AtomicReference<Long> found = new AtomicReference<>(0L);
        query.each(Position.class, (entityId, p) -> {
            Velocity v = this.world.obtainEntityView(entityId).get(Velocity.class);
            if (v != null && p.x() == v.x() && p.y() == v.y()) {
                found.set(entityId);
            }
        });
        assertEquals(e2, found.get());

    }

    @Test
    void findWithMatchEmptyTables() {
        long e1 = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20)).add(Velocity.class).id();
        this.world.obtainEntity(e1).destruct();
        long e2 = this.world.obtainEntity(this.world.entity()).set(new Position(20, 30)).id();

        Query query = this.world.query()
                .with(Position.class)
                .queryFlags(Flecs.QueryMatchEmptyTables)
                .build();

        long found = query.find(Position.class, p -> p.x() == 20);
        assertEquals(e2, found);

    }

    @Test
    void sortBy() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 0));
        this.world.obtainEntity(this.world.entity()).set(new Position(6, 0));
        this.world.obtainEntity(this.world.entity()).set(new Position(2, 0));
        this.world.obtainEntity(this.world.entity()).set(new Position(5, 0));
        this.world.obtainEntity(this.world.entity()).set(new Position(4, 0));

        Query query = this.world.query()
                .with(Position.class)
                .orderBy(Position.class, (ComparatorComponent<Position>) (a, b) -> Float.compare(a.x(), b.x()))
                .build();

        List<Float> actual = new ArrayList<>();
        query.iter(it -> {
            Field<Position> positions = it.field(Position.class, 0);
            for (int i = 0; i < it.count(); i++) {
                actual.add(positions.get(i).x());
            }
        });
        assertEquals(List.of(1.0f, 2.0f, 4.0f, 5.0f, 6.0f), actual);

    }

    @Test
    void signature() {
        Entity entity = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2));

        Query query = this.world.query("Position, [in] Velocity");
        AtomicInteger count = new AtomicInteger();
        query.each(Position.class, (entityId, p) -> count.incrementAndGet());
        assertEquals(1, count.get());

        assertNotNull(query.toStringExpr());

    }

    @Test
    void optionalTerm() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).set(new Velocity(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(30, 40));

        Query query = this.world.query()
                .with(Position.class)
                .with(Velocity.class).optional()
                .build();

        AtomicInteger withVelocity = new AtomicInteger();
        AtomicInteger withoutVelocity = new AtomicInteger();
        query.iter(it -> {
            boolean velocitySet = it.isSet(1);
            Field<Position> positions = it.field(Position.class, 0);
            for (int i = 0; i < it.count(); i++) {
                if (velocitySet) {
                    withVelocity.incrementAndGet();
                } else {
                    withoutVelocity.incrementAndGet();
                }
            }
        });

        assertEquals(1, withVelocity.get());
        assertEquals(1, withoutVelocity.get());

    }

    @Test
    void without() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));
        this.world.obtainEntity(this.world.entity()).set(new Position(30, 40)).set(new Velocity(1, 2));

        Query query = this.world.query()
                .with(Position.class)
                .without(Velocity.class)
                .build();

        assertEquals(1, query.count());
    }

    @Test
    void firstWithTag() {
        long a = this.world.entity();
        long e1 = this.world.obtainEntity(this.world.entity()).add(a).id();
        this.world.obtainEntity(this.world.entity()).add(a);

        Query query = this.world.query().with(a).build();
        assertEquals(e1, query.first());
        assertEquals(2, query.count());
    }

    @Test
    void iterEntities() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));

        Query query = this.world.query().with(Position.class).build();

        List<Long> ids = new ArrayList<>();
        query.iter(it -> {
            Type type = it.type();
            assertTrue(type.count() >= 1);
            assertTrue(type.toString().contains("Position"));
            for (int i = 0; i < it.count(); i++) {
                ids.add(it.entityId(i));
            }
        });
        assertEquals(2, ids.size());
        assertTrue(ids.stream().allMatch(id -> id != 0));

    }

    @Test
    void queryCreatedFromExpr() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.query().expr("Position").build();
        assertEquals(1, query.count());
    }

    @Test
    void variables() {
        long v1 = this.world.obtainEntity(this.world.entity())
                .set(new Position(1, 2)).set(new Velocity(3, 4)).id();
        long v2 = this.world.obtainEntity(this.world.entity())
                .set(new Position(5, 6)).set(new Velocity(7, 8)).id();

        Query query = this.world.query().expr("Position($this), Velocity($v)").build();

        assertEquals(0, query.findVar("this"));
        int varId = query.findVar("v");
        assertTrue(varId > 0);
        assertEquals(-1, query.findVar("nonexistent"));

        List<Long> matchedV = new ArrayList<>();
        query.iter(it -> matchedV.add(it.getVar(varId)));

        assertEquals(2, matchedV.size());
        assertTrue(matchedV.contains(v1));
        assertTrue(matchedV.contains(v2));

    }

    @Test
    void getVarByName() {
        long v1 = this.world.obtainEntity(this.world.entity())
                .set(new Position(1, 2)).set(new Velocity(3, 4)).id();
        this.world.obtainEntity(this.world.entity())
                .set(new Position(5, 6)).set(new Velocity(7, 8));

        Query query = this.world.query().expr("Position($this), Velocity($v)").build();

        List<Long> matchedV = new ArrayList<>();
        query.iter(it -> matchedV.add(it.getVar("v")));

        assertEquals(2, matchedV.size());
        assertTrue(matchedV.contains(v1));

    }

    @Test
    void setVar() {
        long v1 = this.world.obtainEntity(this.world.entity())
                .set(new Position(1, 2)).set(new Velocity(3, 4)).id();
        this.world.obtainEntity(this.world.entity())
                .set(new Position(5, 6)).set(new Velocity(7, 8));

        Query query = this.world.query().expr("Position($this), Velocity($v)").build();

        AtomicInteger count = new AtomicInteger();
        query.run(it -> {
            it.setVar("v", v1);
            while (it.next()) {
                for (int i = 0; i < it.count(); i++) {
                    assertEquals(v1, it.getVar("v"));
                    count.incrementAndGet();
                }
            }
        });

        assertEquals(2, count.get());

    }

    @Test
    void changed() {
        Query query = this.world.query()
                .with(Position.class)
                .detectChanges()
                .build();

        assertTrue(query.changed());

        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        assertTrue(query.changed());

        query.count();
        assertFalse(query.changed());

        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));
        assertTrue(query.changed());

        query.count();
        assertFalse(query.changed());

    }

    @Test
    void iterFieldSelfAndReadonly() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.query(Position.class);
        query.run(it -> {
            while (it.next()) {
                assertTrue(it.isSet(0));
                assertTrue(it.isSelf(0));
                assertFalse(it.isReadonly(0));
            }
        });
    }

    @Test
    void iterSkip() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));

        Query query = this.world.query(Position.class);
        AtomicInteger count = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                count.incrementAndGet();
                it.skip();
            }
        });
        assertEquals(1, count.get());
    }

    @Test
    void iterChanged() {
        Query query = this.world.query(Position.class);

        AtomicInteger changedCount = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                if (it.changed()) {
                    changedCount.incrementAndGet();
                }
            }
        });
        assertEquals(0, changedCount.get());

        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        assertEquals(1, this.world.count(Position.class));
    }

    @Test
    void toJson() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        Query query = this.world.query(Position.class);

        String json = query.toJson();
        assertNotNull(json);
        assertTrue(json.contains("\"results\""));
        assertTrue(json.contains("\"x\":1"));
    }

    @Test
    void toJsonWithDesc() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        Query query = this.world.query(Position.class);

        String json = query.toJson(new IterToJsonDesc()
                .serializeTable(true)
                .serializeEntityIds(true));
        assertNotNull(json);
        assertTrue(json.contains("\"results\""));
        assertTrue(json.contains("\"components\""));

        String planJson = query.toJson(new IterToJsonDesc()
                .serializeQueryPlan(true));
        assertNotNull(planJson);
        assertTrue(planJson.contains("\"query_plan\""));
    }

    @Test
    void fieldGetView() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query(Position.class);
        query.iter(it -> {
            Field<Position> positions = it.field(Position.class, 0);
            for (int i = 0; i < it.count(); i++) {
                PositionView view = positions.getView(i);
                assertEquals(10.0f, view.x());
                assertEquals(20.0f, view.y());
                assertFalse(view instanceof ComponentMutView);
            }
        });
        query.destruct();
    }

    @Test
    void eachViewWithIter() {
        long e = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2))
                .id();

        Query query = this.world.query(Position.class, Velocity.class);
        List<String> values = new ArrayList<>();
        query.eachView(Position.class, Velocity.class, (Iter it, int index, PositionMutView p, VelocityView v) -> {
            p.x(p.x() + v.x());
            values.add(it.entity(index) + "," + index);
        });
        query.destruct();

        assertEquals(List.of(e + ",0"), values);
        assertEquals(11.0f, this.world.obtainEntity(e).get(Position.class).x());
    }

    @Test
    void eachViewWithRecordField() {
        for (int i = 1; i <= 3; i++) {
            this.world.obtainEntity(this.world.entity()).set(new Convoy((byte) 0,
                    new Movement(i),
                    new Position[] {new Position(i, 0), new Position(i * 10, 0)},
                    new Owner(0, new long[2], 0)));
        }

        Query query = this.world.query(Convoy.class);
        query.eachView(Convoy.class, (ConvoyMutView convoy) -> {
            convoy.movement().value(convoy.movement().value() * 100);
            convoy.waypoints(1).y(convoy.waypoints(0).x() + convoy.waypoints(1).x());
        });

        List<String> values = new ArrayList<>();
        query.each(Convoy.class, convoy -> values.add(convoy.movement().value() + "," + convoy.waypoints()[1].y()));
        query.destruct();

        assertEquals(List.of("100,11.0", "200,22.0", "300,33.0"), values);
    }

    @Test
    void worldEach() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).set(new Velocity(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(30, 40)).set(new Velocity(3, 4));

        List<String> values = new ArrayList<>();
        this.world.each(Position.class, Velocity.class, (p, v) -> values.add(p.x() + "," + v.x()));

        assertEquals(List.of("10.0,1.0", "30.0,3.0"), values);
    }

    @Test
    void worldEachWithEntity() {
        long e1 = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).id();
        this.world.obtainEntity(this.world.entity()).set(new Velocity(1, 2));

        List<Long> entities = new ArrayList<>();
        this.world.each(Position.class, (entityId, p) -> entities.add(entityId));

        assertEquals(List.of(e1), entities);
    }

    @Test
    void worldEachView() {
        long e = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2))
                .id();

        this.world.eachView(Position.class, Velocity.class, (PositionMutView p, VelocityView v) -> {
            p.x(p.x() + v.x());
            p.y(p.y() + v.y());
        });

        Position p = this.world.obtainEntity(e).get(Position.class);
        assertEquals(11.0f, p.x());
        assertEquals(22.0f, p.y());
    }

    @Test
    void idFlags() {
        long positionId = this.world.component(Position.class);
        this.world.obtainEntity(positionId).add(Flecs.CanToggle);

        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        entity.disable(Position.class);

        Query query = this.world.queryBuilder()
                .with(Position.class).idFlags(Flecs.Toggle)
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void termFilter() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2)).set(new Velocity(3, 4));

        Query query = this.world.queryBuilder(Position.class)
                .with(Velocity.class).filter()
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void scopeOperators() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2)).set(new Velocity(1, 2));

        Query query = this.world.queryBuilder()
                .with(Position.class)
                .scopeOpen().not()
                .with(Velocity.class).or()
                .with(Mass.class)
                .scopeClose()
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void optionalComponentEach() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.queryBuilder(Position.class, Velocity.class)
                .termAt(1).optional()
                .build();

        AtomicReference<Velocity> seen = new AtomicReference<>();
        query.each(Position.class, Velocity.class, (position, velocity) -> seen.set(velocity));
        assertNull(seen.get());
    }

    @Test
    void termSrcAndSecond() {
        long locatedIn = this.world.entity();
        long newYork = this.world.entity();
        this.world.obtainEntity(this.world.entity()).add(locatedIn, newYork);

        Query query = this.world.query()
                .with(locatedIn).second("$Place")
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void termSrcByName() {
        long game = this.world.entity("Game");
        this.world.obtainEntity(game).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Velocity(1, 2));

        Query query = this.world.queryBuilder(Velocity.class)
                .with(Position.class).src("Game")
                .build();
        assertNotNull(query);
    }

    @Test
    void withNameAndSecond() {
        long target = this.world.entity();

        Query query = this.world.query()
                .with("Position", target)
                .build();
        assertNotNull(query);
    }

    @Test
    void termFlagsIsName() {
        Query query = this.world.queryBuilder()
                .with(Flecs.PredEq).second("Position").flags(Flecs.IsName)
                .build();
        assertNotNull(query);
    }

    @Test
    void toStringTest() {
        Query query = this.world.query(Position.class, Velocity.class);

        assertTrue(query.toString().contains("Position"));
        assertTrue(query.toString().contains("Velocity"));

    }

    @Test
    void iterStageAndFrameOffset() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.query(Position.class);
        AtomicInteger count = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                assertFalse(it.stage().isStage());
                assertTrue(it.frameOffset() >= 0);
                count.incrementAndGet();
            }
        });

        assertTrue(count.get() > 0);
    }

    @Test
    void iterAccessors() {
        long rel = this.world.entity();
        long target = this.world.entity();
        this.world.obtainEntity(this.world.entity()).add(rel, target).set(new Position(1, 2));

        Query query = this.world.query()
                .with(Position.class)
                .with(rel, Flecs.Wildcard)
                .build();

        AtomicInteger count = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                assertEquals(this.world.id(Position.class), it.id(0));
                assertEquals(rel, this.world.obtainId(it.pair(1)).first());
                assertEquals(target, this.world.obtainId(it.pair(1)).second());
                assertTrue(it.size(0) > 0);
                count.incrementAndGet();
            }
        });

        assertEquals(1, count.get());
    }

    @Test
    void accessModifiers() {
        Query inout = this.world.query()
                .with(Position.class)
                .with(Velocity.class).inout(Flecs.In)
                .build();
        assertNotNull(inout);

        Query in = this.world.query()
                .with(Position.class)
                .with(Velocity.class).in()
                .build();
        assertNotNull(in);

        Query out = this.world.query()
                .with(Position.class)
                .with(Velocity.class).out()
                .build();
        assertNotNull(out);
    }

    @Test
    void queryMatchPrefab() {
        this.world.obtainEntity(this.world.prefab()).set(new Position(1, 2));

        Query query = this.world.query()
                .with(Position.class)
                .queryFlags(Flecs.QueryMatchPrefab)
                .build();

        assertEquals(1, query.count());
    }

    @Test
    void destructRemovesQueryCtxEntry() {
        Query query = this.world.query()
                .with(Position.class)
                .ctx(new Object())
                .build();
        long ctxId = ecs_query_t.ctx(query.querySeg).address();
        assertNotNull(ParamRegistry.get(ctxId));

        query.destruct();

        assertNull(ParamRegistry.get(ctxId));
        assertThrows(IllegalStateException.class, query::count);
    }

    @Test
    void worldDestructDestroysTrackedQueries() {
        Query query = this.world.query()
                .with(Position.class)
                .ctx(new Object())
                .build();
        long ctxId = ecs_query_t.ctx(query.querySeg).address();
        assertNotNull(ParamRegistry.get(ctxId));

        this.world.close();

        assertNull(ParamRegistry.get(ctxId));
        assertThrows(IllegalStateException.class, query::count);
        assertDoesNotThrow(query::destruct);
    }

    private long parentWithChildren(float parentX, float parentY, int childCount, List<Long> children) {
        long parent = this.world.entity();
        this.world.obtainEntity(parent).set(new Position(parentX, parentY));
        for (int i = 0; i < childCount; i++) {
            long child = this.world.entity(parent);
            this.world.obtainEntity(child).set(new Velocity(i, i * 10));
            children.add(child);
        }
        return parent;
    }

    @Test
    void eachViewMixesOwnedAndSharedFields() {
        List<Long> children = new ArrayList<>();
        this.parentWithChildren(1, 2, 3, children);
        this.parentWithChildren(5, 6, 2, children);

        Query query = this.world.query()
                .with(Velocity.class)
                .with(Position.class).up(Flecs.ChildOf)
                .build();

        Map<Long, float[]> seen = new HashMap<>();
        query.eachView(Velocity.class, Position.class, (long entityId, VelocityMutView velocity, PositionView position) -> {
            seen.put(entityId, new float[] { velocity.x(), velocity.y(), position.x(), position.y() });
            velocity.x(velocity.x() + position.x());
        });

        assertEquals(5, seen.size());
        for (int i = 0; i < 3; i++) {
            float[] values = seen.get(children.get(i));
            assertArrayEquals(new float[] { i, i * 10, 1, 2 }, values);
        }
        for (int i = 0; i < 2; i++) {
            float[] values = seen.get(children.get(3 + i));
            assertArrayEquals(new float[] { i, i * 10, 5, 6 }, values);
        }
        assertEquals(2.0f, this.world.obtainEntity(children.get(1)).get(Velocity.class).x());
        assertEquals(6.0f, this.world.obtainEntity(children.get(4)).get(Velocity.class).x());
    }

    @Test
    void eachRecordsMixesOwnedAndSharedFields() {
        List<Long> children = new ArrayList<>();
        this.parentWithChildren(3, 4, 4, children);

        Query query = this.world.query()
                .with(Velocity.class)
                .with(Position.class).up(Flecs.ChildOf)
                .build();

        Map<Long, Velocity> velocities = new HashMap<>();
        List<Position> positions = new ArrayList<>();
        query.each(Velocity.class, Position.class, (entityId, velocity, position) -> {
            velocities.put(entityId, velocity);
            positions.add(position);
        });

        assertEquals(4, velocities.size());
        for (int i = 0; i < 4; i++) {
            assertEquals(new Velocity(i, i * 10), velocities.get(children.get(i)));
        }
        positions.forEach(position -> assertEquals(new Position(3, 4), position));
    }

    @Test
    void eachRecordsGivesNullForUnsetOptionalField() {
        long withMass = this.world.entity();
        this.world.obtainEntity(withMass).set(new Position(1, 1)).set(new Mass(7));
        long withoutMass = this.world.entity();
        this.world.obtainEntity(withoutMass).set(new Position(2, 2));

        Query query = this.world.query()
                .with(Position.class)
                .with(Mass.class).optional()
                .build();

        Map<Long, Mass> masses = new HashMap<>();
        AtomicInteger calls = new AtomicInteger();
        query.each(Position.class, Mass.class, (entityId, position, mass) -> {
            calls.incrementAndGet();
            masses.put(entityId, mass);
        });

        assertEquals(2, calls.get());
        assertEquals(new Mass(7), masses.get(withMass));
        assertNull(masses.get(withoutMass));
    }

    @Test
    void queryRunStageIsRealWorld() {
        long other = this.world.entity();
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.query(Position.class);
        query.run(it -> {
            while (it.next()) {
                assertFalse(it.stage().isStage());
                assertSame(it.world(), it.stage());
                it.stage().obtainEntity(other).add(Velocity.class);
            }
        });

        assertTrue(this.world.obtainEntity(other).has(Velocity.class));
    }

    @Test
    void queryOnStageIterStageIsStage() {
        World stage = this.world.getStage(0);
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = stage.query(Position.class);
        AtomicInteger count = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                assertTrue(it.stage().isStage());
                assertSame(stage, it.stage());
                assertFalse(it.world().isStage());
                count.incrementAndGet();
            }
        });
        query.destruct();

        assertEquals(1, count.get());
    }

    @Test
    void structuralChangeAfterDestructIterator() {
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.query(Position.class);
        query.run(it -> {
            assertTrue(it.next());
            it.destruct();
        });

        entity.add(Velocity.class);
        assertTrue(entity.has(Velocity.class));
    }

    @Test
    void queryEachOnTag() {
        this.world.component(Tag.class);
        this.world.obtainEntity(this.world.entity()).add(Tag.class);
        this.world.obtainEntity(this.world.entity()).add(Tag.class);

        AtomicInteger count = new AtomicInteger();
        Query query = this.world.query(Tag.class);
        query.each(Tag.class, (Tag tag) -> {
            assertNotNull(tag);
            count.incrementAndGet();
        });
        query.destruct();

        assertEquals(2, count.get());
    }

    @Test
    void queryEachViewOnTag() {
        this.world.component(Tag.class);
        this.world.obtainEntity(this.world.entity()).add(Tag.class);

        AtomicInteger count = new AtomicInteger();
        Query query = this.world.query(Tag.class);
        query.eachView(Tag.class, (TagView tag) -> count.incrementAndGet());
        query.destruct();

        assertEquals(1, count.get());
    }

    @Test
    void queryEachWithTagAndComponent() {
        this.world.component(Tag.class);
        this.world.obtainEntity(this.world.entity()).add(Tag.class).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).add(Tag.class).set(new Position(3, 4));

        AtomicInteger sum = new AtomicInteger();
        Query query = this.world.query(Tag.class, Position.class);
        query.each(Tag.class, Position.class, (Tag tag, Position position) -> {
            assertNotNull(tag);
            sum.addAndGet((int) position.x());
        });
        query.destruct();

        assertEquals(4, sum.get());
    }

    @Test
    void iterFieldOnTagIsInvalid() {
        this.world.component(Tag.class);
        this.world.obtainEntity(this.world.entity()).add(Tag.class);

        Query query = this.world.query(Tag.class);
        query.run(it -> {
            while (it.next()) {
                assertThrows(AssertionError.class, () -> it.field(Tag.class, 0));
            }
        });
        query.destruct();
    }

    @Test
    void destructIteratorAcrossRuns() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Velocity(1, 2)).add(Position.class);

        Query query = this.world.query(Position.class);
        AtomicInteger runs = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            query.run(it -> {
                assertTrue(it.next());
                it.destruct();
                runs.incrementAndGet();
            });
        }

        assertEquals(3, runs.get());
    }

    @Test
    void nestedIterOnSameQuery() {
        long e1 = this.world.obtainEntity(this.world.entity()).set(new Position(1, 2)).id();
        long e2 = this.world.obtainEntity(this.world.entity()).set(new Position(3, 4)).id();

        Query query = this.world.query(Position.class);
        List<Long> ids = new ArrayList<>();
        query.iter(outer -> {
            for (int i = 0; i < outer.count(); i++) {
                long id = outer.entity(i);
                query.iter(inner -> {
                    for (int j = 0; j < inner.count(); j++) {
                        ids.add(inner.entity(j));
                    }
                });
                assertEquals(id, outer.entity(i));
                assertEquals(id == e1 ? 1.0f : 3.0f, outer.field(Position.class, 0).get(i).x());
            }
        });

        assertEquals(List.of(e1, e2, e1, e2), ids);
    }

    @Test
    void nestedRunOnSameQuery() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.query(Position.class);
        AtomicInteger count = new AtomicInteger();
        query.run(outer -> {
            while (outer.next()) {
                query.run(inner -> {
                    while (inner.next()) {
                        count.addAndGet(inner.count());
                    }
                });
                count.addAndGet(outer.count());
            }
        });

        assertEquals(2, count.get());
    }

    private void positionInheritsMass() {
        this.world.obtainEntity(this.world.id(Position.class)).isA(this.world.id(Mass.class));
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));
    }

    @Test
    void componentInheritanceEach() {
        this.positionInheritsMass();

        List<Float> values = new ArrayList<>();
        Query query = this.world.query(Mass.class);
        query.each(Mass.class, (Mass mass) -> values.add(mass.value()));

        assertEquals(List.of(1.0f, 3.0f), values);
    }

    @Test
    void componentInheritanceEachWithEntityAndIter() {
        this.positionInheritsMass();

        Query query = this.world.query(Mass.class);
        List<Float> byEntity = new ArrayList<>();
        query.each(Mass.class, (long entityId, Mass mass) -> {
            assertEquals(this.world.obtainEntity(entityId).get(Position.class).x(), mass.value());
            byEntity.add(mass.value());
        });
        List<Integer> rows = new ArrayList<>();
        query.each(Mass.class, (Iter it, int row, Mass mass) -> rows.add(row));

        assertEquals(List.of(1.0f, 3.0f), byEntity);
        assertEquals(List.of(0, 1), rows);
    }

    @Test
    void componentInheritanceEachView() {
        this.positionInheritsMass();

        Query query = this.world.query(Mass.class);
        query.eachView(Mass.class, (MassMutView mass) -> mass.value(mass.value() + 10));

        List<Position> positions = new ArrayList<>();
        this.world.query(Position.class).each(Position.class, (Position position) -> positions.add(position));
        assertEquals(List.of(new Position(11, 2), new Position(13, 4)), positions);
    }

    @Test
    void componentInheritanceFind() {
        this.positionInheritsMass();

        Query query = this.world.query(Mass.class);
        long found = query.find(Mass.class, (Mass mass) -> mass.value() == 3.0f);

        assertEquals(new Position(3, 4), this.world.obtainEntity(found).get(Position.class));
    }

    @Test
    void componentInheritanceBaseField() {
        this.positionInheritsMass();

        List<Float> values = new ArrayList<>();
        Query query = this.world.query(Mass.class);
        query.run(it -> {
            while (it.next()) {
                Field<Mass> masses = it.baseField(Mass.class, 0);
                for (int i = 0; i < it.count(); i++) {
                    values.add(masses.get(i).value());
                }
            }
        });

        assertEquals(List.of(1.0f, 3.0f), values);
    }

    @Test
    void sparseComponentEach() {
        this.world.obtainEntity(this.world.id(Position.class)).add(Flecs.Sparse);
        long e1 = this.world.obtainEntity(this.world.entity()).set(new Position(1, 2)).id();
        long e2 = this.world.obtainEntity(this.world.entity()).set(new Position(3, 4)).id();

        Query query = this.world.query(Position.class);
        List<Float> values = new ArrayList<>();
        query.each(Position.class, (Position position) -> values.add(position.x()));
        assertEquals(List.of(1.0f, 3.0f), values);

        List<Long> ids = new ArrayList<>();
        query.each(Position.class, (long entityId, Position position) -> ids.add(entityId));
        assertEquals(List.of(e1, e2), ids);

        assertEquals(e2, query.find(Position.class, (Position position) -> position.x() == 3.0f));
    }

    @Test
    void sparseComponentEachView() {
        this.world.obtainEntity(this.world.id(Position.class)).add(Flecs.Sparse);
        Entity entity = this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query query = this.world.query(Position.class);
        query.eachView(Position.class, (PositionMutView position) -> position.x(position.x() + 10));

        assertEquals(new Position(11, 2), entity.get(Position.class));
    }

    @Test
    void sparseAndTableComponentsEach() {
        this.world.obtainEntity(this.world.id(Position.class)).add(Flecs.Sparse);
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2)).set(new Velocity(5, 6));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4)).set(new Velocity(7, 8));

        List<Float> values = new ArrayList<>();
        Query query = this.world.query(Position.class, Velocity.class);
        query.each(Position.class, Velocity.class, (Position position, Velocity velocity) -> {
            values.add(position.x());
            values.add(velocity.x());
        });

        assertEquals(List.of(1.0f, 5.0f, 3.0f, 7.0f), values);
    }

    @Test
    void dontFragmentComponentEach() {
        this.world.obtainEntity(this.world.id(Position.class)).add(Flecs.DontFragment);
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));

        List<Float> values = new ArrayList<>();
        Query query = this.world.query(Position.class);
        query.each(Position.class, (Position position) -> values.add(position.x()));

        values.sort(Float::compare);
        assertEquals(List.of(1.0f, 3.0f), values);
    }

    @Test
    void sparseComponentFieldAt() {
        this.world.obtainEntity(this.world.id(Position.class)).add(Flecs.Sparse);
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));

        List<Float> values = new ArrayList<>();
        Query query = this.world.query(Position.class);
        query.run(it -> {
            while (it.next()) {
                for (int i = 0; i < it.count(); i++) {
                    values.add(it.fieldAt(Position.class, 0, i).get(0).x());
                }
            }
        });

        assertEquals(List.of(1.0f, 3.0f), values);
    }

    @Test
    void sparseComponentAndTagEach() {
        this.world.component(Tag.class);
        this.world.obtainEntity(this.world.id(Position.class)).add(Flecs.Sparse);
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2)).add(Tag.class);

        List<Float> values = new ArrayList<>();
        Query query = this.world.query(Position.class, Tag.class);
        query.each(Position.class, Tag.class, (Position position, Tag tag) -> {
            assertNotNull(tag);
            values.add(position.x());
        });

        assertEquals(List.of(1.0f), values);
    }
}
