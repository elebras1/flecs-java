package io.github.elebras1.flecs;

import io.github.elebras1.flecs.callback.ComparatorComponent;
import io.github.elebras1.flecs.component.Mass;
import io.github.elebras1.flecs.component.Movement;
import io.github.elebras1.flecs.component.Position;
import io.github.elebras1.flecs.component.Velocity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class QueryBuilderTest {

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
    void oneType() {
        long e1 = this.world.obtainEntity(this.world.entity()).add(Position.class).id();
        this.world.obtainEntity(this.world.entity()).add(Velocity.class);

        Query query = this.world.query().with(Position.class).build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());
    }

    @Test
    void twoTypes() {
        long e1 = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2)).id();
        this.world.obtainEntity(this.world.entity()).set(new Velocity(10, 20));

        Query query = this.world.query().with(Position.class).with(Velocity.class).build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());

        List<Float> xs = new ArrayList<>();
        List<Float> ys = new ArrayList<>();
        query.each(Position.class, (entityId, p) -> {
            xs.add(p.x());
            ys.add(p.y());
        });
        assertEquals(List.of(10.0f), xs);
        assertEquals(List.of(20.0f), ys);
    }

    @Test
    void idTerm() {
        long tag = this.world.entity();
        long e1 = this.world.obtainEntity(this.world.entity()).add(tag).id();
        this.world.obtainEntity(this.world.entity()).set(new Velocity(10, 20));

        Query query = this.world.query().with(tag).build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());
    }

    @Test
    void idPairTerm() {
        long likes = this.world.entity();
        long apples = this.world.entity();
        long pears = this.world.entity();

        long e1 = this.world.obtainEntity(this.world.entity()).add(likes, apples).id();
        this.world.obtainEntity(this.world.entity()).add(likes, pears);

        Query query = this.world.query().with(likes, apples).build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());
    }

    @Test
    void toggleIdInTableType() {
        long positionId = this.world.component(Position.class);
        this.world.obtainEntity(positionId).add(Flecs.CanToggle);

        Entity disabled = this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));
        Entity enabled = this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));
        disabled.disable(Position.class);

        assertTrue(disabled.table().has(Flecs.Toggle | positionId));
        assertFalse(enabled.table().has(Flecs.Toggle | positionId));

        Query query = this.world.query().with(Position.class).build();
        assertEquals(enabled.id(), query.first());
    }

    @Test
    void idPairWildcardTerm() {
        long likes = this.world.entity();
        long apples = this.world.entity();
        long pears = this.world.entity();

        this.world.obtainEntity(this.world.entity()).add(likes, apples);
        this.world.obtainEntity(this.world.entity()).add(likes, pears);

        Query query = this.world.query().with(likes, Flecs.Wildcard).build();
        assertEquals(2, query.count());
    }

    @Test
    void typePairTerm() {
        long target = this.world.entity();
        long e1 = this.world.obtainEntity(this.world.entity())
                .add(this.world.id(Position.class), target).id();

        Query query = this.world.query().with(Position.class, target).build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());
    }

    @Test
    void without() {
        long e1 = this.world.obtainEntity(this.world.entity()).add(Position.class).id();
        this.world.obtainEntity(this.world.entity()).add(Position.class).add(Velocity.class);

        Query query = this.world.query()
                .with(Position.class)
                .without(Velocity.class)
                .build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());
    }

    @Test
    void or() {
        long e1 = this.world.obtainEntity(this.world.entity()).add(Position.class).id();
        long e2 = this.world.obtainEntity(this.world.entity()).add(Velocity.class).id();
        this.world.obtainEntity(this.world.entity()).add(Mass.class);

        Query query = this.world.query()
                .with(Position.class).or()
                .with(Velocity.class)
                .build();
        assertEquals(2, query.count());
        assertTrue(query.entities()[0] == e1 || query.entities()[0] == e2);
    }

    @Test
    void optional() {
        this.world.obtainEntity(this.world.entity()).add(Position.class).add(Velocity.class);
        this.world.obtainEntity(this.world.entity()).add(Position.class);

        Query query = this.world.query()
                .with(Position.class)
                .with(Velocity.class).optional()
                .build();
        assertEquals(2, query.count());
    }

    @Test
    void expr() {
        long e1 = this.world.obtainEntity(this.world.entity())
                .set(new Position(10, 20))
                .set(new Velocity(1, 2)).id();
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query().expr("Position, [in] Velocity").build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());
    }

    @Test
    void stringTerm() {
        long e1 = this.world.obtainEntity(this.world.entity()).add(Position.class).id();

        Query query = this.world.query().with("Position").build();
        assertEquals(1, query.count());
        assertEquals(e1, query.first());
    }

    @Test
    void singletonTerm() {
        this.world.set(new Position(10, 20));
        this.world.obtainEntity(this.world.entity()).set(new Velocity(1, 2));

        Query query = this.world.query()
                .with(Velocity.class)
                .with(Position.class)
                .src(Position.class)
                .build();

        assertEquals(1, query.count());
    }

    @Test
    void explicitSubject() {
        Entity source = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query()
                .with(Position.class)
                .src(source)
                .build();

        AtomicInteger invocations = new AtomicInteger();
        query.iter(it -> {
            Position p = it.field(Position.class, 0).get(0);
            assertEquals(source.id(), it.src(0));
            assertEquals(10.0f, p.x());
            assertEquals(20.0f, p.y());
            invocations.incrementAndGet();
        });
        assertEquals(1, invocations.get());
    }

    @Test
    void cached() {
        this.world.obtainEntity(this.world.entity()).add(Position.class);
        this.world.obtainEntity(this.world.entity()).add(Position.class);

        Query query = this.world.query().with(Position.class).cached().build();
        assertEquals(2, query.count());

        this.world.obtainEntity(this.world.entity()).add(Position.class);
        assertEquals(3, query.count());
    }

    @Test
    void memberIdTerm() {
        long left = this.world.entity();
        long right = this.world.entity();
        this.world.obtainEntity(this.world.entity()).set(new Movement(left));
        this.world.obtainEntity(this.world.entity()).set(new Movement(right));

        assertNotEquals(0, this.world.lookup("Movement::value"));

        Query q = this.world.query().with("Movement.value", left).build();
        assertEquals(1, q.count());
    }

    @Test
    void termAdvancesToNewTerm() {
        long rel = this.world.entity();
        long tgt = this.world.entity();
        this.world.obtainEntity(this.world.entity()).add(rel, tgt);

        Query q = this.world.query()
                .with(Flecs.Any)
                .term().first(rel).second(tgt)
                .build();

        assertEquals(1, q.count());
    }

    @Test
    void termRejectsUninitializedPreviousTerm() {
        assertThrows(IllegalStateException.class, () -> this.world.query().term().term());
    }

    @Test
    void orderBy() {
        this.world.obtainEntity(this.world.entity()).set(new Position(3, 0));
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 0));
        this.world.obtainEntity(this.world.entity()).set(new Position(2, 0));

        Query query = this.world.query()
                .with(Position.class)
                .orderBy(Position.class, (ComparatorComponent<Position>) (a, b) -> Float.compare(a.x(), b.x()))
                .build();

        long[] entities = query.entities();
        assertEquals(3, entities.length);
        assertEquals(1.0f, this.world.obtainEntityView(entities[0]).get(Position.class).x());
        assertEquals(2.0f, this.world.obtainEntityView(entities[1]).get(Position.class).x());
        assertEquals(3.0f, this.world.obtainEntityView(entities[2]).get(Position.class).x());
    }

    @Test
    void inOutShortcuts() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query()
                .with(Position.class).in()
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void termAt() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).set(new Velocity(1, 2));

        Query query = this.world.query()
                .with(Position.class)
                .with(Velocity.class)
                .termAt(0).in()
                .termAt(1).out()
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void queryFlagsAccumulate() {
        Query query = this.world.query()
                .with(Position.class)
                .queryFlags(Flecs.QueryDetectChanges)
                .queryFlags(Flecs.QueryMatchEmptyTables)
                .build();

        assertTrue(query.changed());

        query.count();
        assertFalse(query.changed());

        this.world.obtainEntity(this.world.entity()).set(new Position(3, 4));
        assertTrue(query.changed());

    }

    @Test
    void parent() {
        Entity sun = this.world.obtainEntity(this.world.entity("Sun")).set(new Position(10, 20));
        this.world.obtainEntity(this.world.entity("Earth")).childOf(sun).set(new Position(1, 2));

        Query query = this.world.query()
                .with(Position.class)
                .with(Position.class).termAt(1).parent()
                .build();

        List<String> names = new ArrayList<>();
        List<Float> parentXs = new ArrayList<>();
        query.iter(it -> {
            Field<Position> parental = it.field(Position.class, 1);
            assertEquals(1, parental.count());
            for (int i = 0; i < it.count(); i++) {
                names.add(this.world.obtainEntity(it.entity(i)).name());
                parentXs.add(parental.get(0).x());
            }
        });

        assertEquals(List.of("Earth"), names);
        assertEquals(List.of(10.0f), parentXs);
    }

    @Test
    void parentWithCustomRelationship() {
        long layered = this.world.entity("Layered");
        this.world.obtainEntity(layered).add(Flecs.Traversable);

        Entity root = this.world.obtainEntity(this.world.entity("root")).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity("leaf"))
                .set(new Position(3, 4))
                .add(layered, root.id());

        Query query = this.world.query()
                .with(Position.class)
                .with(Position.class).termAt(1).up(layered)
                .build();

        List<Float> parentXs = new ArrayList<>();
        query.iter(it -> {
            Field<Position> parental = it.field(Position.class, 1);
            for (int i = 0; i < it.count(); i++) {
                parentXs.add(parental.get(0).x());
            }
        });

        assertEquals(List.of(1.0f), parentXs);
    }

    @Test
    void cascade() {
        Entity sun = this.world.obtainEntity(this.world.entity("Sun")).set(new Position(10, 20));
        Entity earth = this.world.obtainEntity(this.world.entity("Earth")).childOf(sun).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity("Moon")).childOf(earth).set(new Position(3, 4));

        Query query = this.world.query()
                .with(Position.class)
                .with(Position.class).termAt(1).cascade()
                .build();

        List<String> names = new ArrayList<>();
        List<Float> parentXs = new ArrayList<>();
        query.iter(it -> {
            Field<Position> parental = it.field(Position.class, 1);
            for (int i = 0; i < it.count(); i++) {
                names.add(this.world.obtainEntity(it.entity(i)).name());
                parentXs.add(parental.get(0).x());
            }
        });

        assertEquals(List.of("Earth", "Moon"), names);
        assertEquals(List.of(10.0f, 1.0f), parentXs);
    }

    @Test
    void cascadeDesc() {
        Entity sun = this.world.obtainEntity(this.world.entity("Sun")).set(new Position(10, 20));
        Entity earth = this.world.obtainEntity(this.world.entity("Earth")).childOf(sun).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity("Moon")).childOf(earth).set(new Position(3, 4));

        Query query = this.world.query()
                .with(Position.class)
                .with(Position.class).termAt(1).cascade().desc()
                .build();

        List<String> names = new ArrayList<>();
        query.iter(it -> {
            for (int i = 0; i < it.count(); i++) {
                names.add(this.world.obtainEntity(it.entity(i)).name());
            }
        });

        assertEquals(List.of("Moon", "Earth"), names);
    }

    @Test
    void selfModifier() {
        this.world.obtainEntity(this.world.entity("root"));
        Entity parent = this.world.obtainEntity(this.world.entity("parent")).childOf(this.world.obtainEntity(this.world.entity("root")))
                .set(new Position(10, 20));
        this.world.obtainEntity(this.world.entity("childOwn")).childOf(parent).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity("childShared")).childOf(parent);

        Query upOnly = this.world.query()
                .with(Position.class).up()
                .build();
        List<String> upNames = new ArrayList<>();
        upOnly.iter(it -> {
            for (int i = 0; i < it.count(); i++) {
                upNames.add(this.world.obtainEntity(it.entity(i)).name());
            }
        });
        upNames.sort(String::compareTo);
        assertEquals(List.of("childOwn", "childShared"), upNames);

        Query selfUp = this.world.query()
                .with(Position.class).self().up()
                .build();
        List<String> selfNames = new ArrayList<>();
        selfUp.iter(it -> {
            for (int i = 0; i < it.count(); i++) {
                selfNames.add(this.world.obtainEntity(it.entity(i)).name());
            }
        });
        selfNames.sort(String::compareTo);
        assertEquals(List.of("childOwn", "childShared", "parent"), selfNames);
    }

    @Test
    void varModifier() {
        long e1 = this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).id();
        this.world.obtainEntity(this.world.entity()).set(new Position(30, 40)).id();

        Query query = this.world.query()
                .with(Position.class).var("target")
                .build();

        AtomicInteger invocations = new AtomicInteger();
        query.run(it -> {
            it.setVar("target", e1);
            while (it.next()) {
                invocations.incrementAndGet();
                Position p = it.field(Position.class, 0).get(0);
                assertEquals(10.0f, p.x());
            }
        });
        assertEquals(1, invocations.get());
    }

    @Test
    void varFirstWithPrefixedName() {
        long positionId = this.world.componentRegistry().getComponentId(Position.class);
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query()
                .with(Position.class).with("$Var")
                .build();

        AtomicInteger invocations = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                assertEquals(1, it.count());
                assertEquals(positionId, it.getVar("Var"));
                invocations.incrementAndGet();
            }
        });
        assertEquals(1, invocations.get());
    }

    @Test
    void varSecondWithPrefixedName() {
        long rel = this.world.entity("VarPrefixedRel");
        long target = this.world.entity("VarPrefixedTarget");
        this.world.obtainEntity(this.world.entity()).add(rel, target);

        Query query = this.world.query()
                .with(rel).second("$Var")
                .build();

        AtomicInteger invocations = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                assertEquals(target, it.getVar("Var"));
                invocations.incrementAndGet();
            }
        });
        assertEquals(1, invocations.get());
    }

    @Test
    void termWithSecondVarString() {
        long rel = this.world.entity("VarStringRel");
        long target = this.world.entity("VarStringTarget");
        this.world.obtainEntity(this.world.entity()).add(rel, target);

        Query query = this.world.query()
                .with(rel, "$Var")
                .build();

        AtomicInteger invocations = new AtomicInteger();
        query.run(it -> {
            while (it.next()) {
                assertEquals(target, it.getVar("Var"));
                invocations.incrementAndGet();
            }
        });
        assertEquals(1, invocations.get());
    }

    @Test
    void readWriteModifiers() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query()
                .with(Position.class)
                .with(Position.class).read()
                .with(Position.class).readWrite()
                .termAt(2).write()
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void inoutModifiers() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query()
                .with(Position.class).inout()
                .with(Position.class).inout(Flecs.In)
                .with(Position.class).termAt(2).filter()
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void queryCtx() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Object ctx = new Object();
        Query query = this.world.query()
                .with(Position.class)
                .ctx(ctx)
                .build();

        assertEquals(ctx, query.getCtx());
        assertEquals(1, query.count());
    }

    @Test
    void iterSetGroup() {
        long region = this.world.entity("Region");
        long region1 = this.world.entity("Region1");
        long region2 = this.world.entity("Region2");

        this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(3, 4));
        this.world.obtainEntity(this.world.entity()).add(region, region2).set(new Position(5, 6));

        Query query = this.world.query()
                .with(Position.class)
                .groupBy(region)
                .cached()
                .build();
        assertEquals(3, query.count());

        AtomicInteger count = new AtomicInteger();
        query.run(it -> {
            it.setGroup(region1);
            while (it.next()) {
                count.addAndGet(it.count());
            }
        });
        assertEquals(2, count.get());
    }

    @Test
    void iterGroupId() {
        long region = this.world.entity("Region");
        long region1 = this.world.entity("Region1");
        long region2 = this.world.entity("Region2");

        this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(3, 4));
        this.world.obtainEntity(this.world.entity()).add(region, region2).set(new Position(5, 6));
        this.world.obtainEntity(this.world.entity()).set(new Position(7, 8));

        Query query = this.world.query().with(Position.class).groupBy(region).build();
        Map<Long, Integer> counts = new HashMap<>();
        query.iter(it -> counts.merge(it.groupId(), it.count(), Integer::sum));
        assertEquals(Map.of(region1, 2, region2, 1, 0L, 1), counts);
    }

    @Test
    void iterGroupIdMultiThreaded() {
        long region = this.world.entity("Region");
        long region1 = this.world.entity("Region1");
        for (int i = 0; i < 10; i++) {
            this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(i, 0));
        }

        this.world.setThreads(2);
        Map<Long, Integer> counts = new ConcurrentHashMap<>();
        this.world.system().with(Position.class).groupBy(region).multiThreaded()
                .iter(it -> counts.merge(it.groupId(), it.count(), Integer::sum));
        this.world.progress();
        assertEquals(Map.of(region1, 10), counts);
    }

    @Test
    void iterGroupIdWithoutGroup() {
        this.world.obtainEntity(this.world.entity()).set(new Position(1, 2));

        Query uncached = this.world.query().with(Position.class).build();
        uncached.iter(it -> assertThrows(AssertionError.class, it::groupId));

        Query ordered = this.world.query().with(Position.class)
                .orderBy(Position.class, (Position a, Position b) -> Float.compare(a.x(), b.x()))
                .build();
        ordered.iter(it -> assertThrows(AssertionError.class, it::groupId));
    }

    @Test
    void queryGroups() {
        long region = this.world.entity("Region");
        long region1 = this.world.entity("Region1");
        long region2 = this.world.entity("Region2");

        Query query = this.world.query().with(Position.class).groupBy(region).build();
        assertEquals(0, query.groups().length);

        this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(1, 2));
        this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(3, 4));
        this.world.obtainEntity(this.world.entity()).add(region, region2).set(new Position(5, 6));

        Map<Long, Integer> counts = new HashMap<>();
        for (long groupId : query.groups()) {
            query.run(it -> {
                it.setGroup(groupId);
                while (it.next()) {
                    counts.merge(groupId, it.count(), Integer::sum);
                }
            });
        }
        assertEquals(Map.of(region1, 2, region2, 1), counts);

        Query uncached = this.world.query().with(Position.class).build();
        assertThrows(AssertionError.class, uncached::groups);
    }

    @Test
    void queryBuilderWithClasses() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).set(new Velocity(1, 2));
        this.world.obtainEntity(this.world.entity()).set(new Position(30, 40));

        Query query = this.world.queryBuilder(Position.class, Velocity.class).build();
        assertEquals(1, query.count());
    }

    @Test
    void exprCannotBeCalledTwice() {
        QueryBuilder builder = this.world.query()
                .with(Position.class)
                .expr("Position($this)");
        try {
            assertThrows(IllegalStateException.class, () -> builder.expr("Velocity($this)"));
        } finally {
            builder.close();
        }
    }

    @Test
    void inoutNoneModifier() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query()
                .with(Position.class)
                .with(Position.class).termAt(1).inoutNone()
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void cacheKind() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20));

        Query query = this.world.query()
                .with(Position.class)
                .cacheKind(Flecs.QueryCacheAuto)
                .build();
        assertEquals(1, query.count());
    }

    @Test
    void termRefBuilderMethods() {
        long rel = this.world.entity("RefBuilderRel");
        long target = this.world.entity("RefBuilderTarget");
        this.world.obtainEntity(this.world.entity()).add(rel, target).set(new Position(10, 20));

        Query viaSecondName = this.world.query()
                .with(Position.class)
                .with(rel).second().name("RefBuilderTarget")
                .build();
        assertEquals(1, viaSecondName.count());

        Query viaFirstSecond = this.world.query()
                .with(rel).first(rel).second(target)
                .build();
        assertEquals(1, viaFirstSecond.count());

        Query viaEntity = this.world.query()
                .with(rel).second().entity(target)
                .build();
        assertEquals(1, viaEntity.count());
    }

    @Test
    void typedTermAt() {
        this.world.obtainEntity(this.world.entity()).set(new Position(10, 20)).set(new Velocity(1, 2));

        Query query = this.world.query()
                .with(Position.class)
                .with(Velocity.class)
                .termAt(Velocity.class).out()
                .build();
        assertEquals(1, query.count());

        QueryBuilder builder = this.world.query().with(Position.class);
        try {
            assertThrows(IllegalArgumentException.class, () -> builder.termAt(0, Velocity.class));
        } finally {
            builder.close();
        }
    }

    @Test
    void groupByCtxAndCallbacks() {
        long region = this.world.entity("GroupCtxRegion");
        long region1 = this.world.entity("GroupCtxRegion1");
        this.world.obtainEntity(this.world.entity()).add(region, region1).set(new Position(1, 2));

        Object ctx = new Object();
        AtomicInteger created = new AtomicInteger();
        AtomicInteger deleted = new AtomicInteger();

        Query query = this.world.query()
                .with(Position.class)
                .groupBy(region)
                .groupByCtx(ctx)
                .onGroupCreate((world, groupId, received) -> {
                    assertSame(ctx, received);
                    created.incrementAndGet();
                    return null;
                })
                .onGroupDelete((world, groupId, groupCtx, received) -> {
                    assertSame(ctx, received);
                    deleted.incrementAndGet();
                })
                .cached()
                .build();
        assertEquals(1, query.count());
        query.destruct();

        assertTrue(created.get() >= 1);
        assertTrue(deleted.get() >= 1);
    }
}
