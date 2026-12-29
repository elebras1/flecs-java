package io.github.elebras1.flecs;

import io.github.elebras1.flecs.callback.*;
import io.github.elebras1.flecs.internal.ComponentRegistry;
import io.github.elebras1.flecs.internal.FlecsLoader;
import io.github.elebras1.flecs.internal.ParamRegistry;
import io.github.elebras1.flecs.internal.QueryTracker;
import io.github.elebras1.flecs.internal.buffer.FlecsBuffers;

import io.github.elebras1.flecs.internal.FlecsAllocator;
import java.lang.foreign.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class World extends WorldBase implements AutoCloseable {
    public static final MemorySegment WHOLE_MEMORY;
    private MemorySegment worldSeg;
    private final Arena arena;
    private final ComponentRegistry componentRegistry;
    private final World realWorld;
    private final Map<Long, SystemCallbacks> systemCallbacks;
    private final Map<Long, ObserverCallbacks> observerCallbacks;
    private final Object queryLock = new Object();
    private final QueryTracker queries = new QueryTracker();
    private final FlecsBuffers buffers;
    private final FlecsContext context;
    private World[] stages;
    private final boolean owned;
    private boolean destroyed;
    private long importingModule;
    private long ctxId;
    private final Set<Long> trackedCtxIds;
    private final AtomicReference<Throwable> hookFailure;

    static {
        FlecsLoader.load();
        WHOLE_MEMORY = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);
    }

    public World() {
        this.arena = Arena.ofConfined();
        this.worldSeg = flecs_h.ecs_init();
        if (this.worldSeg.address() == 0) {
            throw new IllegalStateException("Flecs world initialization failed");
        }
        this.realWorld = this;
        this.componentRegistry = new ComponentRegistry(this.worldSeg);
        this.systemCallbacks = new HashMap<>();
        this.observerCallbacks = new HashMap<>();
        this.buffers = new FlecsBuffers();
        this.context = new FlecsContext(this);
        this.stages = new World[] { null };
        this.destroyed = false;
        this.importingModule = 0;
        this.owned = true;
        this.trackedCtxIds = ConcurrentHashMap.newKeySet();
        this.hookFailure = new AtomicReference<>();
    }

    World(MemorySegment stageSeg, ComponentRegistry componentRegistry, World realWorld) {
        this.arena = Arena.ofShared();
        this.worldSeg = stageSeg;
        this.componentRegistry = componentRegistry;
        this.realWorld = realWorld;
        this.systemCallbacks = new HashMap<>();
        this.observerCallbacks = new HashMap<>();
        this.buffers = new FlecsBuffers();
        this.context = new FlecsContext(this);
        this.destroyed = false;
        this.importingModule = 0;
        this.owned = false;
        this.trackedCtxIds = ConcurrentHashMap.newKeySet();
        this.hookFailure = new AtomicReference<>();
    }

    public long entity() {
        this.checkDestroyed();
        return flecs_h.ecs_cpp_new(this.worldSeg, 0, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL);
    }

    public long entity(long parentId) {
        this.checkDestroyed();
        return this.entity(parentId, null);
    }

    public long entity(FlecsParent parent) {
        this.checkDestroyed();
        return flecs_h.ecs_new_w_parent(this.worldSeg, parent.value(), MemorySegment.NULL);
    }

    public long entity(FlecsParent parent, String name) {
        this.checkDestroyed();
        MemorySegment nameSegment = name == null ? MemorySegment.NULL : this.buffers.stringRing().set(name);
        return flecs_h.ecs_new_w_parent(this.worldSeg, parent.value(), nameSegment);
    }

    public long entity(String name) {
        this.checkDestroyed();
        Objects.requireNonNull(name, "name");

        MemorySegment nameSeg = this.buffers.stringRing().set(name);
        MemorySegment separatorSeg = this.buffers.stringRing().separator();
        MemorySegment descSeg = this.buffers.entityDescBuffer().get();
        ecs_entity_desc_t.name(descSeg, nameSeg);
        ecs_entity_desc_t.sep(descSeg, separatorSeg);
        ecs_entity_desc_t.root_sep(descSeg, separatorSeg);

        return flecs_h.ecs_entity_init(this.worldSeg, descSeg);
    }

    public long entity(long parentId, String name) {
        this.checkDestroyed();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment nameSeg = name == null ? MemorySegment.NULL : arena.allocateFrom(name);
            MemorySegment descSeg = ecs_entity_desc_t.allocate(arena);
            ecs_entity_desc_t.name(descSeg, nameSeg);
            ecs_entity_desc_t.parent(descSeg, parentId);
            ecs_entity_desc_t.sep(descSeg, arena.allocateFrom("::"));
            ecs_entity_desc_t.root_sep(descSeg, arena.allocateFrom("::"));

            return flecs_h.ecs_entity_init(this.worldSeg, descSeg);
        }
    }

    public Entity obtainEntity(long entityId) {
        if (entityId <= 0) {
            throw new IllegalArgumentException("Invalid entity ID: " + entityId);
        }
        return new Entity(this, entityId);
    }

    public EntityView obtainEntityView(long entityId) {
        if (entityId <= 0) {
            throw new IllegalArgumentException("Invalid entity ID: " + entityId);
        }

        return this.context.getEntityView(entityId);
    }

    public Id obtainId(long id) {
        return new Id(this, id);
    }

    MemorySegment getComponentBuffer(long size) {
        return this.buffers.componentBuffer().ensure(size);
    }

    public long[] entityBulk(int count) {
        this.checkDestroyed();
        try(Arena tempArena = Arena.ofConfined()) {
            MemorySegment descSeg = ecs_bulk_desc_t.allocate(tempArena);
            ecs_bulk_desc_t.count(descSeg, count);
            ecs_bulk_desc_t.entities(descSeg, MemorySegment.NULL);

            MemorySegment idsSegment = flecs_h.ecs_bulk_init(this.worldSeg, descSeg);

            return idsSegment.asSlice(0, (long) count * Long.BYTES).toArray(ValueLayout.JAVA_LONG);
        }
    }

    public final long[] entityBulk(int count, Class<?>... componentClasses) {
        this.checkDestroyed();

        if (count <= 0) {
            throw new IllegalArgumentException("Count must be positive");
        }

        if (componentClasses == null || componentClasses.length == 0) {
            return this.entityBulk(count);
        }

        if (componentClasses.length > 32) {
            throw new IllegalArgumentException("Cannot have more than 32 components in bulk creation");
        }

        try (Arena tempArena = Arena.ofConfined()) {
            long[] componentIds = new long[componentClasses.length];
            for (int i = 0; i < componentClasses.length; i++) {
                long componentId = this.componentRegistry().getComponentId(componentClasses[i]);
                if (componentId == -1) {
                    throw new IllegalStateException("Component " + componentClasses[i].getSimpleName() + " is not registered. Call world.component() first.");
                }
                componentIds[i] = componentId;
            }

            MemorySegment descSeg = ecs_bulk_desc_t.allocate(tempArena);

            ecs_bulk_desc_t._canary(descSeg, 0);
            ecs_bulk_desc_t.entities(descSeg, MemorySegment.NULL);
            ecs_bulk_desc_t.count(descSeg, count);

            MemorySegment idsArray = ecs_bulk_desc_t.ids(descSeg);
            for (int i = 0; i < componentIds.length; i++) {
                idsArray.setAtIndex(ValueLayout.JAVA_LONG, i, componentIds[i]);
            }

            ecs_bulk_desc_t.data(descSeg, MemorySegment.NULL);
            ecs_bulk_desc_t.table(descSeg, MemorySegment.NULL);

            MemorySegment entitiesSeg = flecs_h.ecs_bulk_init(this.worldSeg, descSeg);

            return entitiesSeg.asSlice(0, (long) count * Long.BYTES).toArray(ValueLayout.JAVA_LONG);
        }
    }

    public Id pair(long first, long second) {
        this.checkDestroyed();
        long pairId = flecs_h.ecs_make_pair(first, second);
        return new Id(this, pairId);
    }

    public Id pair(Entity first, Entity secondEntity) {
        return this.pair(first.id(), secondEntity.id());
    }

    public Id pair(Class<?> first, long second) {
        long firstId = this.componentRegistry.getComponentId(first);
        return this.pair(firstId, second);
    }

    public Id pair(Class<?> first, Entity second) {
        long firstId = this.componentRegistry.getComponentId(first);
        return this.pair(firstId, second.id());
    }

    public long makeAlive(long entityId) {
        this.checkDestroyed();
        flecs_h.ecs_make_alive(this.worldSeg, entityId);
        return entityId;
    }

    public void setVersion(long entityId) {
        this.checkDestroyed();
        flecs_h.ecs_set_version(this.worldSeg, entityId);
    }

    public int getVersion(long entityId) {
        this.checkDestroyed();
        return flecs_h.ecs_get_version(entityId);
    }

    public EntityRange rangeNew(int min, int max) {
        this.checkDestroyed();
        return new EntityRange(flecs_h.ecs_entity_range_new(this.worldSeg, min, max));
    }

    public void rangeSet(EntityRange range) {
        this.checkDestroyed();
        flecs_h.ecs_entity_range_set(this.worldSeg, range.seg());
    }

    public long stripGeneration(long entityId) {
        this.checkDestroyed();
        return flecs_h.ecs_strip_generation(entityId);
    }

    public EntityRange rangeGet() {
        this.checkDestroyed();
        MemorySegment rangeSeg = flecs_h.ecs_entity_range_get(this.worldSeg);
        if (rangeSeg.address() == 0) {
            return null;
        }

        return new EntityRange(rangeSeg);
    }

    public long prefab() {
        this.checkDestroyed();
        return flecs_h.ecs_new_w_id(this.worldSeg, Flecs.Prefab);
    }

    public long prefab(String name) {
        this.checkDestroyed();
        long prefabId = this.entity(name);
        flecs_h.ecs_add_id(this.worldSeg, prefabId, Flecs.Prefab);
        return prefabId;
    }

    public long prefab(Class<?> componentClass) {
        this.checkDestroyed();
        long componentId = this.componentRegistry().register(componentClass);
        flecs_h.ecs_add_id(this.worldSeg, componentId, Flecs.Prefab);
        return componentId;
    }

    public boolean progress(float deltaTime) {
        this.checkDestroyed();
        return flecs_h.ecs_progress(this.worldSeg, deltaTime);
    }

    public boolean progress() {
        return progress(0.0f);
    }

    public QueryBuilder query() {
        this.checkDestroyed();
        return new QueryBuilder(this);
    }

    public Query query(Class<?>... componentClasses) {
        this.checkDestroyed();
        QueryBuilder queryBuilder = new QueryBuilder(this);
        for(Class<?> componentClass : componentClasses) {
            queryBuilder.with(componentClass);
        }
        return queryBuilder.build();
    }

    public Query query(String expr) {
        this.checkDestroyed();
        return this.query().expr(expr).build();
    }

    public QueryBuilder queryBuilder(Class<?>... componentClasses) {
        this.checkDestroyed();
        QueryBuilder queryBuilder = new QueryBuilder(this);
        for (Class<?> componentClass : componentClasses) {
            queryBuilder.with(componentClass);
        }
        return queryBuilder;
    }

    public <T> long component(Class<T> componentClass) {
        this.checkDestroyed();
        Objects.requireNonNull(componentClass, "componentClass");
        return this.componentRegistry.register(componentClass);
    }

    public <T> long component(Class<T> componentClass, Consumer<ComponentHooks<T>> configuration) {
        this.checkDestroyed();
        Objects.requireNonNull(componentClass, "componentClass");
        Objects.requireNonNull(configuration, "configuration");
        long id = this.component(componentClass);
        Component<T> component = this.componentRegistry.getComponent(componentClass);
        ComponentHooks<T> hooks = new ComponentHooks<>(this, component);
        configuration.accept(hooks);
        hooks.install(this.worldSeg, id);
        return id;
    }

    public long id(Class<?> componentClass) {
        this.checkDestroyed();
        return this.componentRegistry.getComponentId(componentClass);
    }

    public <E extends Enum<E>> long id(E constant) {
        return this.toEntity(constant);
    }

    public long entity(Class<?> componentClass) {
        this.checkDestroyed();
        return this.componentRegistry.ensureEntity(componentClass);
    }

    public <E extends Enum<E>> long entity(E constant) {
        return this.toEntity(constant);
    }

    public int count(long componentId) {
        this.checkDestroyed();
        return flecs_h.ecs_count_id(this.worldSeg, componentId);
    }

    public int count(Entity entity) {
        return count(entity.id());
    }

    public int count(Class<?> componentClass) {
        this.checkDestroyed();
        long componentId = this.componentRegistry.getComponentId(componentClass);
        return flecs_h.ecs_count_id(this.worldSeg, componentId);
    }

    public int count(long first, long second) {
        this.checkDestroyed();
        long pairId = flecs_h.ecs_make_pair(first, second);
        return flecs_h.ecs_count_id(this.worldSeg, pairId);
    }

    public int count(Entity first, Entity second) {
        return this.count(first.id(), second.id());
    }

    public <T> int count(Class<T> first, long second) {
        long firstId = this.componentRegistry.getComponentId(first);
        return this.count(firstId, second);
    }

    public <A, B> int count(Class<A> first, Class<B> second) {
        long firstId = this.componentRegistry.getComponentId(first);
        long secondId = this.componentRegistry.getComponentId(second);
        return this.count(firstId, secondId);
    }

    public void deleteWith(long id) {
        this.checkDestroyed();
        flecs_h.ecs_delete_with(this.worldSeg, id);
    }

    public void deleteWith(Class<?> componentClass) {
        this.deleteWith(this.componentRegistry.getComponentId(componentClass));
    }

    public void deleteWith(long first, long second) {
        this.deleteWith(flecs_h.ecs_make_pair(first, second));
    }

    public void deleteWith(Class<?> first, long second) {
        this.deleteWith(this.componentRegistry.getComponentId(first), second);
    }

    public void deleteWith(Class<?> first, Class<?> second) {
        this.deleteWith(this.componentRegistry.getComponentId(first), this.componentRegistry.getComponentId(second));
    }

    public void removeAll(long componentId) {
        this.checkDestroyed();
        flecs_h.ecs_remove_all(this.worldSeg, componentId);
    }

    public void removeAll(Id component) {
        this.checkDestroyed();
        flecs_h.ecs_remove_all(this.worldSeg, component.id());
    }

    public <T> void removeAll(Class<T> componentClass) {
        long componentId = this.componentRegistry.getComponentId(componentClass);
        this.removeAll(componentId);
    }

    public int deleteEmptyTables(int clearGeneration, int deleteGeneration) {
        return this.deleteEmptyTables(clearGeneration, deleteGeneration, 0.0, 0);
    }

    public int deleteEmptyTables(int clearGeneration, int deleteGeneration, double timeBudgetSeconds, int offset) {
        this.checkDestroyed();
        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment descSeg = ecs_delete_empty_tables_desc_t.allocate(tempArena);
            ecs_delete_empty_tables_desc_t.clear_generation(descSeg, (short) clearGeneration);
            ecs_delete_empty_tables_desc_t.delete_generation(descSeg, (short) deleteGeneration);
            ecs_delete_empty_tables_desc_t.time_budget_seconds(descSeg, timeBudgetSeconds);
            ecs_delete_empty_tables_desc_t.offset(descSeg, offset);

            return flecs_h.ecs_delete_empty_tables(this.worldSeg, descSeg);
        }
    }

    public void runPostFrame(Runnable action) {
        this.checkDestroyed();
        MemorySegment ctxSeg = this.registerCallbackCtx(action);
        long ctxId = ctxSeg.get(ValueLayout.JAVA_LONG, 0);
        this.trackCtx(ctxId);
        MemorySegment actionSeg = ecs_fini_action_t.allocate((world, ctx) -> {
            long id = ctx.get(ValueLayout.JAVA_LONG, 0);
            Object cb = ParamRegistry.get(id);
            if (cb instanceof Runnable runnable) {
                runnable.run();
            }
            ParamRegistry.remove(id);
            World.this.untrackCtx(id);
        }, this.arena);
        flecs_h.ecs_run_post_frame(this.worldSeg, actionSeg, ctxSeg);
    }

    public void atfini(Runnable action) {
        this.checkDestroyed();
        MemorySegment ctxSeg = this.registerCallbackCtx(action);
        MemorySegment actionSeg = ecs_fini_action_t.allocate((world, ctx) -> {
            long id = ctx.get(ValueLayout.JAVA_LONG, 0);
            Object cb = ParamRegistry.get(id);
            if (cb instanceof Runnable runnable) {
                runnable.run();
            }
            ParamRegistry.remove(id);
        }, this.arena);
        flecs_h.ecs_atfini(this.worldSeg, actionSeg, ctxSeg);
    }

    private MemorySegment registerCallbackCtx(Runnable action) {
        long id = ParamRegistry.put(action);
        MemorySegment ctxSeg = this.arena.allocate(ValueLayout.JAVA_LONG);
        ctxSeg.set(ValueLayout.JAVA_LONG, 0, id);
        return ctxSeg;
    }

    public SystemBuilder system() {
        this.checkDestroyed();
        return new SystemBuilder(this);
    }

    public SystemBuilder system(Class<?>... componentClasses) {
        this.checkDestroyed();
        SystemBuilder systemBuilder = new SystemBuilder(this);
        for (Class<?> componentClass : componentClasses) {
            systemBuilder.with(componentClass);
        }
        return systemBuilder;
    }

    public SystemBuilder system(String name) {
        this.checkDestroyed();
        Objects.requireNonNull(name, "name");
        return new SystemBuilder(this, name);
    }

    public SystemBuilder system(String name, Class<?>... componentClasses) {
        this.checkDestroyed();
        Objects.requireNonNull(name, "name");
        SystemBuilder systemBuilder = new SystemBuilder(this, name);
        for (Class<?> componentClass : componentClasses) {
            systemBuilder.with(componentClass);
        }
        return systemBuilder;
    }

    public <E extends Enum<E>> long enumeration(Class<E> enumClass) {
        this.checkDestroyed();
        return this.componentRegistry.registerEnum(enumClass);
    }

    public <E extends Enum<E>> long toEntity(Class<E> enumClass, E constant) {
        this.checkDestroyed();
        long enumId = this.componentRegistry.getComponentId(enumClass);
        return this.componentRegistry.getOrLookupConstant(enumClass, enumId, constant);
    }

    public <E extends Enum<E>> long toEntity(E constant) {
        this.checkDestroyed();
        Objects.requireNonNull(constant, "constant");
        return this.toEntity(constant.getDeclaringClass(), constant);
    }

    public void units() {
        this.checkDestroyed();
        try (Arena arena = Arena.ofConfined()) {
            importModule(arena, "FlecsUnits", flecs_h.FlecsUnitsImport$address());
        }
    }

    public UnitBuilder unit(String name) {
        this.checkDestroyed();
        return new UnitBuilder(this, name);
    }

    public void metrics() {
        this.checkDestroyed();
        this.units();
        try (Arena arena = Arena.ofConfined()) {
            importModule(arena, "FlecsMetrics", flecs_h.FlecsMetricsImport$address());
        }
    }

    public MetricBuilder metric(long entityId) {
        this.checkDestroyed();
        return new MetricBuilder(this, entityId);
    }

    public MetricBuilder metric(Entity entity) {
        return this.metric(entity.id());
    }

    public MetricBuilder metric(String name) {
        long entityId = this.entity(name);
        return this.metric(entityId);
    }

    public void alerts() {
        this.checkDestroyed();
        this.metrics();
        try (Arena arena = Arena.ofConfined()) {
            importModule(arena, "FlecsAlerts", flecs_h.FlecsAlertsImport$address());
        }
    }

    public AlertBuilder alert(String name) {
        this.checkDestroyed();
        return new AlertBuilder(this, name);
    }

    public EventBuilder event(long eventId) {
        this.checkDestroyed();
        return new EventBuilder(this, eventId);
    }

    public EventBuilder event(Entity event) {
        return this.event(event.id());
    }

    public <T> EventBuilder event(Class<T> eventClass) {
        long eventId = this.componentRegistry.getComponentId(eventClass);
        return this.event(eventId);
    }

    public ObserverBuilder observer() {
        this.checkDestroyed();
        return new ObserverBuilder(this);
    }

    public ObserverBuilder observer(Class<?>... componentClasses) {
        this.checkDestroyed();
        ObserverBuilder observerBuilder = new ObserverBuilder(this);
        for (Class<?> componentClass : componentClasses) {
            observerBuilder.with(componentClass);
        }
        return observerBuilder;
    }

    public ObserverBuilder observer(String name) {
        this.checkDestroyed();
        Objects.requireNonNull(name, "name");
        return new ObserverBuilder(this, name);
    }

    public ObserverBuilder observer(String name, Class<?>... componentClasses) {
        this.checkDestroyed();
        Objects.requireNonNull(name, "name");
        ObserverBuilder observerBuilder = new ObserverBuilder(this, name);
        for (Class<?> componentClass : componentClasses) {
            observerBuilder.with(componentClass);
        }
        return observerBuilder;
    }

    public Timer timer() {
        this.checkDestroyed();
        return new Timer(this, this.entity());
    }

    public Timer timer(long entityId) {
        this.checkDestroyed();
        return new Timer(this, entityId);
    }

    public ScriptBuilder script(String code) {
        this.checkDestroyed();
        return new ScriptBuilder(this, code);
    }

    public void setThreads(int threads) {
        this.checkDestroyed();
        if (threads < 0) {
            throw new IllegalArgumentException("threads must be >= 0: " + threads);
        }
        flecs_h.ecs_set_threads(this.worldSeg, threads);

        this.resetStages();
    }

    public void setTaskThreads(int taskThreads) {
        this.checkDestroyed();
        if (taskThreads < 0) {
            throw new IllegalArgumentException("taskThreads must be >= 0: " + taskThreads);
        }
        flecs_h.ecs_set_task_threads(this.worldSeg, taskThreads);

        this.resetStages();
    }

    public void setPipeline(Pipeline pipeline) {
        this.setPipeline(pipeline.id());
    }

    public void setPipeline(long pipelineId) {
        this.checkDestroyed();
        flecs_h.ecs_set_pipeline(this.worldSeg, pipelineId);
    }

    public Pipeline getPipeline() {
        this.checkDestroyed();
        long pipelineId = flecs_h.ecs_get_pipeline(this.worldSeg);
        if (pipelineId == 0) {
            return null;
        }
        return new Pipeline(this, pipelineId);
    }

    public long getMaxId() {
        this.checkDestroyed();
        return flecs_h.ecs_get_max_id(this.worldSeg);
    }

    public void each(EntityCallback entityCallback) {
        this.checkDestroyed();
        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment entitiesSeg = flecs_h.ecs_get_entities(tempArena, this.worldSeg);
            int count = ecs_entities_t.alive_count(entitiesSeg);

            MemorySegment entityIdsSeg = ecs_entities_t.ids(entitiesSeg).reinterpret((long) count * Long.BYTES);

            for (int i = 0; i < count; i++) {
                entityCallback.accept(entityIdsSeg.getAtIndex(ValueLayout.JAVA_LONG, i));
            }
        }
    }

    public long[] entities() {
        this.checkDestroyed();
        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment entitiesSeg = flecs_h.ecs_get_entities(tempArena, this.worldSeg);
            int aliveCount = ecs_entities_t.alive_count(entitiesSeg);

            if (aliveCount > 0) {
                return ecs_entities_t.ids(entitiesSeg).reinterpret((long) aliveCount * Long.BYTES).toArray(ValueLayout.JAVA_LONG);
            }

            return new long[0];
        }
    }

    public void exclusiveAccessBegin(String threadName) {
        this.checkDestroyed();

        if (threadName == null) {
            flecs_h.ecs_exclusive_access_begin(this.worldSeg, MemorySegment.NULL);
        } else {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment nameSegment = arena.allocateFrom(threadName);
                flecs_h.ecs_exclusive_access_begin(this.worldSeg, nameSegment);
            }
        }
    }

    public void exclusiveAccessBegin() {
        this.checkDestroyed();
        flecs_h.ecs_exclusive_access_begin(this.worldSeg, MemorySegment.NULL);
    }

    public void exclusiveAccessEnd(boolean lockWorld) {
        this.checkDestroyed();
        flecs_h.ecs_exclusive_access_end(this.worldSeg, lockWorld);
    }

    public void shrink() {
        this.checkDestroyed();
        flecs_h.ecs_shrink(this.worldSeg);
    }

    public void dim(int numberEntities) {
        this.checkDestroyed();
        flecs_h.ecs_dim(this.worldSeg, numberEntities);
    }

    public float frameBegin(float deltaTime) {
        this.checkDestroyed();
        return flecs_h.ecs_frame_begin(this.worldSeg, deltaTime);
    }

    public void frameEnd() {
        this.checkDestroyed();
        flecs_h.ecs_frame_end(this.worldSeg);
    }

    public void quit() {
        this.checkDestroyed();
        flecs_h.ecs_quit(this.worldSeg);
    }

    public boolean shouldQuit() {
        this.checkDestroyed();
        return flecs_h.ecs_should_quit(this.worldSeg);
    }

    public void measureFrameTime(boolean enable) {
        this.checkDestroyed();
        flecs_h.ecs_measure_frame_time(this.worldSeg, enable);
    }

    public void measureSystemTime(boolean enable) {
        this.checkDestroyed();
        flecs_h.ecs_measure_system_time(this.worldSeg, enable);
    }

    public void setTargetFps(float fps) {
        this.checkDestroyed();
        flecs_h.ecs_set_target_fps(this.worldSeg, fps);
    }

    public void setTimeScale(float scale) {
        this.checkDestroyed();
        flecs_h.ecs_set_time_scale(this.worldSeg, scale);
    }

    public <T> Ref<T> getRef(Class<T> componentClass) {
        long componentId = this.componentRegistry.getComponentId(componentClass);
        return new Ref<>(this, componentId, componentClass);
    }

    public WorldInfo getInfo() {
        this.checkDestroyed();

        MemorySegment infoSeg = flecs_h.ecs_get_world_info(this.worldSeg);
        if (infoSeg.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("Failed to get world info");
        }

        infoSeg = infoSeg.reinterpret(ecs_world_info_t.layout().byteSize());

        return new WorldInfo(
                ecs_world_info_t.last_component_id(infoSeg),
                ecs_world_info_t.delta_time_raw(infoSeg),
                ecs_world_info_t.delta_time(infoSeg),
                ecs_world_info_t.time_scale(infoSeg),
                ecs_world_info_t.target_fps(infoSeg),
                ecs_world_info_t.frame_time_total(infoSeg),
                ecs_world_info_t.system_time_total(infoSeg),
                ecs_world_info_t.emit_time_total(infoSeg),
                ecs_world_info_t.merge_time_total(infoSeg),
                ecs_world_info_t.rematch_time_total(infoSeg),
                ecs_world_info_t.world_time_total(infoSeg),
                ecs_world_info_t.world_time_total_raw(infoSeg),
                ecs_world_info_t.frame_count_total(infoSeg),
                ecs_world_info_t.merge_count_total(infoSeg),
                ecs_world_info_t.eval_comp_monitors_total(infoSeg),
                ecs_world_info_t.rematch_count_total(infoSeg),
                ecs_world_info_t.id_create_total(infoSeg),
                ecs_world_info_t.id_delete_total(infoSeg),
                ecs_world_info_t.table_create_total(infoSeg),
                ecs_world_info_t.table_delete_total(infoSeg),
                ecs_world_info_t.pipeline_build_count_total(infoSeg),
                ecs_world_info_t.systems_ran_total(infoSeg),
                ecs_world_info_t.observers_ran_total(infoSeg),
                ecs_world_info_t.queries_ran_total(infoSeg),
                ecs_world_info_t.tag_id_count(infoSeg),
                ecs_world_info_t.component_id_count(infoSeg),
                ecs_world_info_t.pair_id_count(infoSeg),
                ecs_world_info_t.table_count(infoSeg),
                ecs_world_info_t.creation_time(infoSeg),
                extractCommandStats(infoSeg),
                extractNamePrefix(infoSeg)
        );
    }

    private WorldInfo.CommandStats extractCommandStats(MemorySegment info) {
        MemorySegment commandSeg = ecs_world_info_t.cmd(info);
        return new WorldInfo.CommandStats(
                ecs_world_info_t.cmd.add_count(commandSeg),
                ecs_world_info_t.cmd.remove_count(commandSeg),
                ecs_world_info_t.cmd.delete_count(commandSeg),
                ecs_world_info_t.cmd.clear_count(commandSeg),
                ecs_world_info_t.cmd.set_count(commandSeg),
                ecs_world_info_t.cmd.ensure_count(commandSeg),
                ecs_world_info_t.cmd.modified_count(commandSeg),
                ecs_world_info_t.cmd.discard_count(commandSeg),
                ecs_world_info_t.cmd.event_count(commandSeg),
                ecs_world_info_t.cmd.other_count(commandSeg),
                ecs_world_info_t.cmd.batched_entity_count(commandSeg),
                ecs_world_info_t.cmd.batched_command_count(commandSeg)
        );
    }

    private String extractNamePrefix(MemorySegment info) {
        MemorySegment namePrefixSeg = ecs_world_info_t.name_prefix(info);
        if (namePrefixSeg.equals(MemorySegment.NULL)) {
            return null;
        }
        return namePrefixSeg.reinterpret(Long.MAX_VALUE).getString(0);
    }

    public void setStageCount(int count) {
        this.checkDestroyed();
        if (count <= 0) {
            throw new IllegalArgumentException("count must be > 0: " + count);
        }
        flecs_h.ecs_set_stage_count(this.worldSeg, count);

        this.resetStages();
    }

    private void resetStages() {
        if (this.stages == null) {
            throw new IllegalStateException("Stage operations are not supported on a stage world");
        }
        int stageCount = flecs_h.ecs_get_stage_count(this.worldSeg);
        if (stageCount > this.stages.length) {
            this.stages = Arrays.copyOf(this.stages, stageCount);
        }
        for (int i = 0; i < stageCount; i++) {
            if (this.stages[i] != null) {
                this.stages[i].worldSeg = flecs_h.ecs_get_stage(this.worldSeg, i);
            }
        }
    }

    public int getStageCount() {
        this.checkDestroyed();
        return flecs_h.ecs_get_stage_count(this.worldSeg);
    }

    public World getStage(int stageId) {
        this.checkDestroyed();
        if (this.stages == null) {
            throw new IllegalStateException("getStage() is not supported on a stage world");
        }
        if( stageId < 0 || stageId >= this.getStageCount()) {
            throw new IllegalArgumentException("Invalid stage ID: " + stageId);
        }

        World stage = this.stages[stageId];
        if(stage == null) {
            MemorySegment stageSeg = flecs_h.ecs_get_stage(this.worldSeg, stageId);
            stage = new World(stageSeg, this.componentRegistry, this.realWorld);
            this.stages[stageId] = stage;
        }
        return stage;
    }

    public int getStageId() {
        this.checkDestroyed();
        return flecs_h.ecs_stage_get_id(this.worldSeg);
    }

    public World realWorld() {
        return this.realWorld;
    }

    public World stage() {
        this.checkDestroyed();
        MemorySegment stageSeg = flecs_h.ecs_stage_new(this.worldSeg);
        return new World(stageSeg, this.componentRegistry, this.realWorld);
    }

    public World asyncStage() {
        this.checkDestroyed();
        MemorySegment stageSeg = flecs_h.ecs_stage_new(this.worldSeg);
        flecs_h.flecs_poly_release_(stageSeg);
        return new World(stageSeg, this.componentRegistry, this.realWorld);
    }

    public void freeStage() {
        if (this.worldSeg != null && this.worldSeg.address() != 0) {
            flecs_h.ecs_stage_free(this.worldSeg);
        }
    }

    public void merge() {
        this.checkDestroyed();
        flecs_h.ecs_merge(this.worldSeg);
    }

    public boolean readonlyBegin(boolean multiThreaded) {
        this.checkDestroyed();
        return flecs_h.ecs_readonly_begin(this.worldSeg, multiThreaded);
    }

    public boolean readonlyBegin() {
        return this.readonlyBegin(false);
    }

    public void readonlyEnd() {
        this.checkDestroyed();
        flecs_h.ecs_readonly_end(this.worldSeg);
    }

    public boolean isReadonly() {
        this.checkDestroyed();
        return flecs_h.ecs_stage_is_readonly(this.worldSeg);
    }

    public void setCtx(Object ctx) {
        this.checkDestroyed();
        if (this.ctxId != 0) {
            ParamRegistry.remove(this.ctxId);
            this.ctxId = 0;
        }

        if (ctx == null) {
            flecs_h.ecs_set_ctx(this.worldSeg, MemorySegment.NULL, MemorySegment.NULL);
            return;
        }

        long id = ParamRegistry.put(ctx);
        this.ctxId = id;
        flecs_h.ecs_set_ctx(this.worldSeg, MemorySegment.ofAddress(id), MemorySegment.NULL);
    }

    public Object getCtx() {
        this.checkDestroyed();
        MemorySegment ctxSeg = flecs_h.ecs_get_ctx(this.worldSeg);
        if (ctxSeg == null || ctxSeg.address() == 0) {
            return null;
        }
        return ParamRegistry.get(ctxSeg.address());
    }

    void trackCtx(long id) {
        if (id != 0) {
            this.trackedCtxIds.add(id);
        }
    }

    void untrackCtx(long id) {
        if (id != 0) {
            this.trackedCtxIds.remove(id);
        }
    }

    public boolean isStage() {
        this.checkDestroyed();
        return flecs_h.ecs_is_stage(this.worldSeg);
    }

    public long setScope(long scopeId) {
        this.checkDestroyed();
        return flecs_h.ecs_set_scope(this.worldSeg, scopeId);
    }

    public long getScope() {
        this.checkDestroyed();
        return flecs_h.ecs_get_scope(this.worldSeg);
    }

    public long[] setLookupPath(long[] searchPath) {
        this.checkDestroyed();
        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment pathSeg = tempArena.allocate(ValueLayout.JAVA_LONG, searchPath.length + 1);
            MemorySegment.copy(searchPath, 0, pathSeg, ValueLayout.JAVA_LONG, 0, searchPath.length);
            MemorySegment oldPathSeg = flecs_h.ecs_set_lookup_path(this.worldSeg, pathSeg);
            if (oldPathSeg.address() == 0) {
                return new long[0];
            }
            int len = 0;
            while (oldPathSeg.getAtIndex(ValueLayout.JAVA_LONG, len) != 0L) {
                len++;
            }

            long[] oldPath = new long[len];
            MemorySegment.copy(oldPathSeg, ValueLayout.JAVA_LONG, 0, oldPath, 0, len);
            return oldPath;
        }
    }

    public long lookup(String name) {
        Objects.requireNonNull(name, "name");
        return lookup(name, "::", "::", true);
    }

    public long lookup(String name, String sep, String rootSep, boolean recursive) {
        this.checkDestroyed();
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(sep, "sep");
        Objects.requireNonNull(rootSep, "rootSep");
        var ring = this.buffers.stringRing();
        MemorySegment nameSeg = ring.set(name);
        MemorySegment sepSeg = "::".equals(sep) ? ring.separator() : ring.set(sep);
        MemorySegment rootSepSeg = "::".equals(rootSep) ? ring.separator() : ring.set(rootSep);
        return flecs_h.ecs_lookup_path_w_sep(this.worldSeg, 0, nameSeg, sepSeg, rootSepSeg, recursive);
    }

    public PipelineBuilder pipeline() {
        this.checkDestroyed();
        return new PipelineBuilder(this);
    }

    public PipelineBuilder pipeline(String name) {
        this.checkDestroyed();
        return new PipelineBuilder(this, name);
    }

    public void runPipeline(long pipelineId, float deltaTime) {
        this.checkDestroyed();
        flecs_h.ecs_run_pipeline(this.worldSeg, pipelineId, deltaTime);
    }

    public void runPipeline(Pipeline pipeline, float deltaTime) {
        this.runPipeline(pipeline.id(), deltaTime);
    }

    MemorySegment worldSeg() {
        this.checkDestroyed();
        if (this.hookFailure.get() != null) {
            Throwable failure = this.hookFailure.getAndSet(null);
            if (failure != null) {
                throw (failure instanceof RuntimeException runtimeException) ? runtimeException : new IllegalStateException(failure);
            }
        }
        return this.worldSeg;
    }

    void reportHookFailure(String hook, Throwable cause) {
        this.hookFailure.compareAndSet(null, new IllegalStateException("Flecs component hook '" + hook + "' failed", cause));
    }

    public Arena arena() {
        return this.arena;
    }

    ComponentRegistry componentRegistry() {
        this.checkDestroyed();
        return this.componentRegistry;
    }

    private void checkDestroyed() {
        if (this.destroyed) {
            throw new IllegalStateException("The Flecs world has already been destroyed");
        }
    }

    public String toJson(boolean serializeBuiltin, boolean serializeModules) {
        this.checkDestroyed();

        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment options = ecs_world_to_json_desc_t.allocate(tempArena);
            ecs_world_to_json_desc_t.serialize_builtin(options, serializeBuiltin);
            ecs_world_to_json_desc_t.serialize_modules(options, serializeModules);

            MemorySegment jsonSeg = flecs_h.ecs_world_to_json(this.worldSeg, options);
            if (jsonSeg.address() == 0) {
                return null;
            }

            String json = jsonSeg.getString(0);
            FlecsAllocator.free(jsonSeg);
            return json;
        }
    }

    public String toJson() {
        return this.toJson(false, false);
    }

    public void fromJson(String json) {
        this.checkDestroyed();
        if (json == null || json.isEmpty()) {
            throw new IllegalArgumentException("JSON cannot be null or empty");
        }

        try (Arena tempArena = Arena.ofConfined()) {
            byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
            MemorySegment jsonSeg = tempArena.allocate(jsonBytes.length + 1);
            jsonSeg.asSlice(0, jsonBytes.length).copyFrom(MemorySegment.ofArray(jsonBytes));
            jsonSeg.set(ValueLayout.JAVA_BYTE, jsonBytes.length, (byte)0);

            MemorySegment resultSeg = flecs_h.ecs_world_from_json(this.worldSeg, jsonSeg, MemorySegment.NULL);
            if (resultSeg.address() == 0) {
                throw new RuntimeException("Failed to parse JSON into world");
            }
        }
    }

    public AppBuilder app() {
        this.checkDestroyed();
        return new AppBuilder(this);
    }

    public <T> World set(T value) {
        this.singleton(value.getClass()).set(value);
        return this;
    }

    public <T> World set(T value, long second) {
        this.singleton(value.getClass()).set(value, second);
        return this;
    }

    public <T> World set(T value, Class<?> second) {
        return this.set(value, this.componentRegistry.getComponentId(second));
    }

    public <V extends ComponentView> World insert(Class<?> componentClass, ComponentView1Callback<V> callback) {
        this.singleton(componentClass).insert(componentClass, callback);
        return this;
    }

    public <T> T get(Class<T> componentClass) {
        return this.singleton(componentClass).get(componentClass);
    }

    public <T> T tryGet(Class<T> componentClass) {
        return this.singleton(componentClass).tryGet(componentClass);
    }

    public <T> T get(Class<T> first, long second) {
        return this.singleton(first).get(first, second);
    }

    public <T> T tryGet(Class<T> first, long second) {
        return this.singleton(first).tryGet(first, second);
    }

    public <T> T get(Class<T> first, Class<?> second) {
        return this.singleton(first).get(first, second);
    }

    public <T> T tryGet(Class<T> first, Class<?> second) {
        return this.singleton(first).tryGet(first, second);
    }

    public <V extends ComponentView> V getView(Class<?> componentClass) {
        return this.singleton(componentClass).getView(componentClass);
    }

    public <V extends ComponentView> V tryGetView(Class<?> componentClass) {
        return this.singleton(componentClass).tryGetView(componentClass);
    }

    public <V extends ComponentView> V getView(Class<?> first, long second) {
        return this.singleton(first).getView(first, second);
    }

    public <V extends ComponentView> V tryGetView(Class<?> first, long second) {
        return this.singleton(first).tryGetView(first, second);
    }

    public <V extends ComponentMutView> V getMutView(Class<?> componentClass) {
        return this.singleton(componentClass).getMutView(componentClass);
    }

    public <V extends ComponentMutView> V tryGetMutView(Class<?> componentClass) {
        return this.singleton(componentClass).tryGetMutView(componentClass);
    }

    public <V extends ComponentMutView> V getMutView(Class<?> first, long second) {
        return this.singleton(first).getMutView(first, second);
    }

    public <V extends ComponentMutView> V tryGetMutView(Class<?> first, long second) {
        return this.singleton(first).tryGetMutView(first, second);
    }

    public <V extends ComponentMutView> V ensure(Class<?> componentClass) {
        return this.singleton(componentClass).ensure(componentClass);
    }

    public <V extends ComponentMutView> V ensure(Class<?> first, long second) {
        return this.singleton(first).ensure(first, second);
    }

    public World modified(Class<?> componentClass) {
        this.singleton(componentClass).modified(componentClass);
        return this;
    }

    public boolean has(long id) {
        this.checkDestroyed();
        return this.obtainEntity(id).has(id);
    }

    public boolean has(Class<?> componentClass) {
        return this.singleton(componentClass).has(componentClass);
    }

    public boolean has(long first, long second) {
        this.checkDestroyed();
        return this.obtainEntity(first).has(first, second);
    }

    public boolean has(Class<?> first, long second) {
        return this.singleton(first).has(first, second);
    }

    public boolean has(Class<?> first, Class<?> second) {
        return this.singleton(first).has(first, second);
    }

    public World add(long id) {
        this.checkDestroyed();
        this.obtainEntity(id).add(id);
        return this;
    }

    public World add(Class<?> componentClass) {
        this.singleton(componentClass).add(componentClass);
        return this;
    }

    public World add(long first, long second) {
        this.checkDestroyed();
        this.obtainEntity(first).add(first, second);
        return this;
    }

    public World add(Class<?> first, long second) {
        this.singleton(first).add(first, second);
        return this;
    }

    public World add(Class<?> first, Class<?> second) {
        this.singleton(first).add(first, second);
        return this;
    }

    public World remove(long id) {
        this.checkDestroyed();
        this.obtainEntity(id).remove(id);
        return this;
    }

    public World remove(Class<?> componentClass) {
        this.singleton(componentClass).remove(componentClass);
        return this;
    }

    public World remove(long first, long second) {
        this.checkDestroyed();
        this.obtainEntity(first).remove(first, second);
        return this;
    }

    public World remove(Class<?> first, long second) {
        this.singleton(first).remove(first, second);
        return this;
    }

    public World remove(Class<?> first, Class<?> second) {
        this.singleton(first).remove(first, second);
        return this;
    }

    public long target(Class<?> first) {
        return this.target(first, 0);
    }

    public long target(Class<?> first, int index) {
        return this.singleton(first).target(first, index);
    }

    public long target(Class<?> componentClass, long first, int index) {
        return this.singleton(componentClass).target(first, index);
    }

    public long target(long first) {
        return this.target(first, 0);
    }

    public long target(long first, int index) {
        this.checkDestroyed();
        return this.obtainEntity(first).target(first, index);
    }

    public void importModule(BuiltinModule module) {
        this.checkDestroyed();
        try (Arena arena = Arena.ofConfined()) {
            importModule(arena, module.name(), module.importFunction());
        }
    }

    public Entity module(FlecsModule module) {
        this.checkDestroyed();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment nameSeg = arena.allocateFrom(module.name());

            MemorySegment descSeg = ecs_component_desc_t.allocate(arena);
            ecs_component_desc_t.entity(descSeg, 0);

            long moduleEntity = flecs_h.ecs_module_init(this.worldSeg, nameSeg, descSeg);
            if (moduleEntity == 0) {
                throw new IllegalStateException("Failed to initialize module: " + module.name());
            }

            flecs_h.ecs_set_scope(this.worldSeg, moduleEntity);
            this.importingModule = moduleEntity;

            return new Entity(this, moduleEntity);
        }
    }

    public Entity importModule(FlecsModule module) {
        this.checkDestroyed();

        long moduleEntity;
        try (Arena pathArena = Arena.ofConfined()) {
            MemorySegment pathSeg = flecs_h.flecs_module_path_from_c(pathArena.allocateFrom(module.name()));
            moduleEntity = flecs_h.ecs_lookup(this.worldSeg, pathSeg);
            FlecsAllocator.free(pathSeg);
        }
        if (moduleEntity != 0 && flecs_h.ecs_has_id(this.worldSeg, moduleEntity, Flecs.Module)) {
            return new Entity(this, moduleEntity);
        }

        long previousScope = flecs_h.ecs_get_scope(this.worldSeg);
        long previousImportingModule = this.importingModule;
        try {
            module.initModule(this);

            if (this.importingModule == previousImportingModule) {
                throw new IllegalStateException(
                    "Module '" + module.name() + "' must call world.module(this) in initModule");
            }

            return new Entity(this, this.importingModule);
        } finally {
            this.importingModule = previousImportingModule;
            flecs_h.ecs_set_scope(this.worldSeg, previousScope);
        }
    }

    private void importModule(Arena arena, String moduleName, MemorySegment moduleImportFunction) {
        MemorySegment moduleNameSeg = arena.allocateFrom(moduleName);
        long moduleId = flecs_h.ecs_import_c(this.worldSeg, moduleImportFunction, moduleNameSeg);
        if (moduleId == 0) {
            throw new IllegalStateException("Failed to import module: " + moduleName);
        }
    }

    public boolean exists(long entityId) {
        this.checkDestroyed();
        return flecs_h.ecs_exists(this.worldSeg, entityId);
    }

    public boolean exists(Entity entity) {
        return this.exists(entity.id());
    }

    public boolean exists(Class<?> componentClass) {
        long componentId = this.componentRegistry.getComponentId(componentClass);
        return this.exists(componentId);
    }

    public boolean isAlive(long entityId) {
        this.checkDestroyed();
        return flecs_h.ecs_is_alive(this.worldSeg, entityId);
    }

    public boolean isAlive(Entity entity) {
        return this.isAlive(entity.id());
    }

    public boolean isAlive(Class<?> componentClass) {
        long componentId = this.componentRegistry.getComponentId(componentClass);
        return this.isAlive(componentId);
    }

    public long getAlive(long entityId) {
        this.checkDestroyed();
        return flecs_h.ecs_get_alive(this.worldSeg, entityId);
    }

    public long getAlive(Entity entity) {
        return this.getAlive(entity.id());
    }

    public long getAlive(Class<?> componentClass) {
        long componentId = this.componentRegistry.getComponentId(componentClass);
        return this.getAlive(componentId);
    }

    public float deltaTime() {
        this.checkDestroyed();

        MemorySegment infoSeg = flecs_h.ecs_get_world_info(this.worldSeg);
        if (infoSeg.address() == 0) {
            throw new IllegalStateException("Failed to get world info");
        }

        return ecs_world_info_t.delta_time(infoSeg);
    }

    public TypeInfo typeInfo(long componentId) {
        this.checkDestroyed();
        MemorySegment typeInfoSeg = flecs_h.ecs_get_type_info(this.worldSeg, componentId);
        if (typeInfoSeg == null || typeInfoSeg.address() == 0) {
            return null;
        }

        typeInfoSeg = typeInfoSeg.reinterpret(ecs_type_info_t.layout().byteSize());

        MemorySegment nameSeg = ecs_type_info_t.name(typeInfoSeg);
        String name = (nameSeg == null || nameSeg.address() == 0) ? null : nameSeg.getString(0);

        return new TypeInfo(
                ecs_type_info_t.size(typeInfoSeg),
                ecs_type_info_t.alignment(typeInfoSeg),
                ecs_type_info_t.component(typeInfoSeg),
                name
        );
    }

    public <T> TypeInfo typeInfo(Class<T> componentClass) {
        long componentId = this.componentRegistry.getComponentId(componentClass);
        return this.typeInfo(componentId);
    }

    public Entity singleton(Class<?> componentClass) {
        this.checkDestroyed();
        long componentId = this.componentRegistry.getComponentId(componentClass);
        return new Entity(this, componentId);
    }

    public WorldStats stats() {
        this.checkDestroyed();

        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment statsSeg = ecs_world_stats_t.allocate(tempArena);
            flecs_h.ecs_world_stats_get(this.worldSeg, statsSeg);
            long t = ecs_world_stats_t.t(statsSeg);

            return new WorldStats(
                    statsGaugeAvg(ecs_world_stats_t.entities.count(ecs_world_stats_t.entities(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.entities.not_alive_count(ecs_world_stats_t.entities(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.tables.count(ecs_world_stats_t.tables(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.tables.empty_count(ecs_world_stats_t.tables(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.components.tag_count(ecs_world_stats_t.components(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.components.component_count(ecs_world_stats_t.components(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.components.pair_count(ecs_world_stats_t.components(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.components.type_count(ecs_world_stats_t.components(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.queries.query_count(ecs_world_stats_t.queries(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.queries.observer_count(ecs_world_stats_t.queries(statsSeg)), t),
                    statsGaugeAvg(ecs_world_stats_t.queries.system_count(ecs_world_stats_t.queries(statsSeg)), t),
                    statsCounterValue(ecs_world_stats_t.frame.systems_ran(ecs_world_stats_t.frame(statsSeg)), t),
                    statsCounterValue(ecs_world_stats_t.frame.observers_ran(ecs_world_stats_t.frame(statsSeg)), t),
                    statsCounterValue(ecs_world_stats_t.frame.event_emit_count(ecs_world_stats_t.frame(statsSeg)), t),
                    statsGaugeAvgFloat(ecs_world_stats_t.performance.delta_time(ecs_world_stats_t.performance(statsSeg)), t),
                    statsGaugeAvgFloat(ecs_world_stats_t.performance.fps(ecs_world_stats_t.performance(statsSeg)), t)
            );
        }
    }

    FlecsContext viewCache() {
        return this.context;
    }

    void registerSystemCallbacks(long systemId, IterCallback iterCallback, RunCallback runCallback, EntityCallback entityCallback) {
        if (iterCallback != null || runCallback != null || entityCallback != null) {
            this.systemCallbacks.put(systemId, new SystemCallbacks(iterCallback, runCallback, entityCallback));
        }
    }

    void registerObserverCallbacks(long observerId, IterCallback iterCallback, RunCallback runCallback, EntityCallback entityCallback) {
        if (iterCallback != null || runCallback != null || entityCallback != null) {
            this.observerCallbacks.put(observerId, new ObserverCallbacks(iterCallback, runCallback, entityCallback));
        }
    }

    void unregisterSystemCallbacks(long systemId) {
        this.systemCallbacks.remove(systemId);
    }

    void unregisterObserverCallbacks(long observerId) {
        this.observerCallbacks.remove(observerId);
    }

    void trackQuery(Query query) {
        long address = query.querySeg.address();
        if (address != 0) {
            synchronized (this.queryLock) {
                this.queries.put(address, query);
            }
        }
    }

    void untrackQuery(Query query) {
        long address = query.querySeg.address();
        if (address != 0) {
            synchronized (this.queryLock) {
                this.queries.remove(address);
            }
        }
    }

    boolean isDestroyed() {
        return this.destroyed;
    }

    private long statsGaugeAvg(MemorySegment metric, long t) {
        return (long) ecs_gauge_t.avg(ecs_metric_t.gauge(metric), t);
    }

    private float statsGaugeAvgFloat(MemorySegment metric, long t) {
        return ecs_gauge_t.avg(ecs_metric_t.gauge(metric), t);
    }

    private double statsCounterValue(MemorySegment metric, long t) {
        return ecs_counter_t.value(ecs_metric_t.counter(metric), t);
    }

    private void closeQueries() {
        List<Query> snapshot = new ArrayList<>(this.queries.size());
        synchronized (this.queryLock) {
            this.queries.forEachValue(snapshot::add);
        }
        for (Query query : snapshot) {
            query.destruct();
        }
    }

    @Override
    public void close() {
        if (!this.destroyed) {
            if (this.worldSeg != null && this.worldSeg.address() != 0) {
                this.closeQueries();
                if (this.owned) {
                    for (World stage : this.stages) {
                        if (stage != null && stage != this) {
                            stage.closeQueries();
                        }
                    }
                }
            }
            if (this.owned && this.worldSeg != null && this.worldSeg.address() != 0) {
                flecs_h.ecs_fini(this.worldSeg);
                for(World stage : this.stages) {
                    if (stage != null && stage != this) {
                        stage.arena.close();
                        stage.destroyed = true;
                    }
                }
            }

            for (long id : this.trackedCtxIds) {
                ParamRegistry.remove(id);
            }
            this.trackedCtxIds.clear();
            if (this.ctxId != 0) {
                ParamRegistry.remove(this.ctxId);
                this.ctxId = 0;
            }

            this.buffers.close();

            if (this.arena != null) {
                this.arena.close();
            }
        }
        this.destroyed = true;
    }

    @Override
    public String toString() {
        if (this.destroyed) {
            return "World[destroyed]";
        }
        return String.format("World[0x%x]", this.worldSeg.address());
    }
}

