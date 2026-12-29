package io.github.elebras1.flecs;

import io.github.elebras1.flecs.internal.FlecsAllocator;
import io.github.elebras1.flecs.internal.ParamRegistry;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

public class Iter {

    private MemorySegment iterSeg;
    private final World world;
    private final World stage;
    private final Field<?>[] fields;
    private final Table table;
    private int count;

    Iter(MemorySegment iterSeg, World stage) {
        this.iterSeg = iterSeg;
        this.world = stage.realWorld();
        this.stage = stage;
        this.fields = new Field[32];
        this.table = new Table(stage, MemorySegment.NULL);
        this.count = -1;
    }

    void setIterSeg(MemorySegment iterSeg) {
        this.iterSeg = iterSeg;
        this.count = ecs_iter_t.count(iterSeg);
    }

    public World world() {
        return this.world;
    }

    public World stage() {
        return this.stage;
    }

    public int frameOffset() {
        assert this.iterSeg.address() != 0 : "Iterator is not set";
        assert (ecs_iter_t.flags(this.iterSeg) & flecs_h.EcsIterIsValid()) != 0 : "operation invalid before calling next()";
        return ecs_iter_t.frame_offset(this.iterSeg);
    }

    public boolean next() {
        assert this.iterSeg.address() != 0 : "Iterator is not set";
        boolean hasNext = flecs_h.ecs_iter_next(this.iterSeg);
        this.count = hasNext ? ecs_iter_t.count(this.iterSeg) : 0;
        return hasNext;
    }

    public int count() {
        assert this.iterSeg.address() != 0 : "Iterator is not set";
        assert this.count >= 0 : "Iterator has not been advanced";
        return this.count;
    }

    public long entityId(int index) {
        assert this.iterSeg.address() != 0 : "Iterator is not set";
        assert index >= 0 && index < this.count : "The index must be between 0 and count - 1.";

        MemorySegment entities = ecs_iter_t.entities(this.iterSeg);
        if (entities.address() == 0) {
            throw new IllegalStateException("Entities array is null");
        }
        return entities.getAtIndex(ValueLayout.JAVA_LONG, index);
    }

    public long entity(int index) {
        return this.entityId(index);
    }

    public float deltaTime() {
        return ecs_iter_t.delta_time(this.iterSeg);
    }

    public float deltaSystemTime() {
        return ecs_iter_t.delta_system_time(this.iterSeg);
    }

    private void checkField(int index) {
        assert this.iterSeg.address() != 0 : "Iterator is not set";
        assert index >= 0 && index < this.fieldCount() : "The field index must be between 0 and field count - 1.";
    }

    @SuppressWarnings("unchecked")
    public <T> Field<T> field(Class<T> componentClass, int index) {
        this.checkField(index);
        assert (ecs_iter_t.row_fields(this.iterSeg) & (1 << index)) == 0 : "use fieldAt to access fields for sparse components";
        assert flecs_h.ecs_field_stride(this.iterSeg, (byte) index) == flecs_h.ecs_field_size(this.iterSeg, (byte) index) : "field is matched on a derived component, use baseField";

        Field<T> field = (Field<T>) this.fields[index];
        boolean shared = !flecs_h.ecs_field_is_self(this.iterSeg, (byte) index);
        int fieldCount = shared ? 1 : this.count();

        if (field == null) {
            Component<T> component = this.world.componentRegistry().getComponent(componentClass);
            assert component.size() != 0 : "operation invalid for empty type";
            MemorySegment columnSeg = flecs_h.ecs_field_w_size(this.iterSeg, component.size(), (byte) index);
            field = new Field<>(columnSeg, fieldCount, this.stage, componentClass, shared);
            this.fields[index] = field;
        } else {
            MemorySegment columnSeg = flecs_h.ecs_field_w_size(this.iterSeg, field.componentSize(), (byte) index);
            field.reset(columnSeg, fieldCount, shared, field.componentSize());
        }

        return field;
    }

    public <T> Field<T> baseField(Class<T> componentClass, int index) {
        this.checkField(index);
        Field<T> field = this.fieldObject(componentClass, index);
        boolean shared = !flecs_h.ecs_field_is_self(this.iterSeg, (byte) index);
        MemorySegment columnSeg = flecs_h.ecs_base_field_w_size(this.iterSeg, field.componentSize(), (byte) index);
        field.reset(columnSeg, shared ? 1 : this.count(), shared, flecs_h.ecs_field_stride(this.iterSeg, (byte) index));
        return field;
    }

    public <T> Field<T> fieldAt(Class<T> componentClass, int index, int row) {
        this.checkField(index);
        Field<T> field = this.fieldObject(componentClass, index);
        MemorySegment columnSeg = flecs_h.ecs_field_at_w_size(this.iterSeg, field.componentSize(), (byte) index, row);
        field.reset(columnSeg, 1, false, field.componentSize());
        return field;
    }

    @SuppressWarnings("unchecked")
    private <T> Field<T> fieldObject(Class<T> componentClass, int index) {
        Field<T> field = (Field<T>) this.fields[index];
        if (field == null) {
            field = new Field<>(MemorySegment.NULL, 0, this.stage, componentClass, false);
            this.fields[index] = field;
        }
        return field;
    }

    public long src(int index) {
        this.checkField(index);
        return flecs_h.ecs_field_src(this.iterSeg, (byte) index);
    }

    public boolean isSet(int index) {
        this.checkField(index);

        int setFields = ecs_iter_t.set_fields(this.iterSeg);
        return (setFields & (1 << index)) != 0;
    }

    public boolean isSelf(int index) {
        this.checkField(index);
        return flecs_h.ecs_field_is_self(this.iterSeg, (byte) index);
    }

    public boolean isReadonly(int index) {
        this.checkField(index);
        return flecs_h.ecs_field_is_readonly(this.iterSeg, (byte) index);
    }

    public boolean changed() {
        return flecs_h.ecs_iter_changed(this.iterSeg);
    }

    public void skip() {
        flecs_h.ecs_iter_skip(this.iterSeg);
    }

    public void setGroup(long groupId) {
        flecs_h.ecs_iter_set_group(this.iterSeg, groupId);
    }

    public long groupId() {
        assert this.iterSeg.address() != 0 : "Iterator is not set";
        assert this.hasGroup() : "groupId is only valid while iterating a cached query without orderBy";
        return flecs_h.ecs_iter_get_group(this.iterSeg);
    }

    private boolean hasGroup() {
        MemorySegment it = this.iterSeg;
        while (ecs_iter_t.chain_it(it).address() != 0) {
            it = ecs_iter_t.chain_it(it);
        }
        MemorySegment queryIter = ecs_iter_private_t.iter.query(ecs_iter_private_t.iter(ecs_iter_t.priv_(it)));
        return ecs_iter_t.query(it).address() != 0 && ecs_query_iter_t.group(queryIter).address() != 0;
    }

    public String toJson() {
        return this.toJson(null);
    }

    public String toJson(IterToJsonDesc desc) {
        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment descSeg = MemorySegment.NULL;
            if (desc != null) {
                MemorySegment querySeg = ecs_iter_t.query(this.iterSeg);
                if (querySeg != null && querySeg.address() != 0) {
                    desc.query(querySeg);
                }
                descSeg = desc.allocate(tempArena);
            }
            MemorySegment jsonSeg = flecs_h.ecs_iter_to_json(this.iterSeg, descSeg);
            if (jsonSeg.address() == 0) {
                return null;
            }

            String json = jsonSeg.reinterpret(Long.MAX_VALUE).getString(0);
            FlecsAllocator.free(jsonSeg);
            return json;
        }
    }

    public Table otherTable() {
        MemorySegment tableSeg = ecs_iter_t.other_table(this.iterSeg);
        if (tableSeg == null || tableSeg.address() == 0) {
            return null;
        }
        return new Table(this.stage, tableSeg);
    }

    public long id(int index) {
        this.checkField(index);

        MemorySegment ids = ecs_iter_t.ids(this.iterSeg);
        if (ids.address() == 0) {
            return 0;
        }

        return ids.getAtIndex(ValueLayout.JAVA_LONG, index);
    }

    public long pair() {
        return this.pair(0);
    }

    public long pair(int index) {
        long id = this.id(index);
        assert (id & flecs_h.ECS_PAIR()) == flecs_h.ECS_PAIR() : "Field is not a pair: " + index;
        return id;
    }

    public int size(int index) {
        this.checkField(index);

        MemorySegment sizes = ecs_iter_t.sizes(this.iterSeg);
        if (sizes.address() == 0) {
            return 0;
        }

        return sizes.getAtIndex(ValueLayout.JAVA_INT, index);
    }

    public int fieldCount() {
        return Byte.toUnsignedInt(ecs_iter_t.field_count(this.iterSeg));
    }

    public long event() {
        return ecs_iter_t.event(this.iterSeg);
    }

    public Type type() {
        MemorySegment tableSeg = ecs_iter_t.table(this.iterSeg);
        if (tableSeg.address() == 0) {
            return new Type(this.stage, MemorySegment.NULL);
        }
        MemorySegment typeSeg = flecs_h.ecs_table_get_type(tableSeg);
        return new Type(this.stage, typeSeg);
    }

    public Table table() {
        MemorySegment tableSeg = ecs_iter_t.table(this.iterSeg);
        if (tableSeg.address() == 0) {
            return null;
        }
        this.table.reset(tableSeg);
        return this.table;
    }

    @SuppressWarnings("unchecked")
    public <T> T param() {
        long id = ecs_iter_t.param(this.iterSeg).address();
        return (T) ParamRegistry.get(id);
    }

    @SuppressWarnings("unchecked")
    public <T> T payload(Class<T> payloadClass) {
        Component<T> component = this.world.componentRegistry().getComponent(payloadClass);
        if (component.size() == 0) {
            return component.read(MemorySegment.NULL, 0);
        }

        MemorySegment paramSeg = ecs_iter_t.param(this.iterSeg);
        if (paramSeg == null || paramSeg.address() == 0) {
            return null;
        }

        MemorySegment dataSeg = paramSeg.reinterpret(component.size());
        return component.read(dataSeg, 0);
    }

    public long getVar(int varId) {
        return flecs_h.ecs_iter_get_var(this.iterSeg, varId);
    }

    public long getVar(String name) {
        int varId = this.findVar(name);
        if (varId < 0) {
            return 0;
        }
        return this.getVar(varId);
    }

    public void setVar(int varId, long entityId) {
        flecs_h.ecs_iter_set_var(this.iterSeg, varId, entityId);
    }

    public void setVar(String name, long entityId) {
        int varId = this.findVar(name);
        if (varId < 0) {
            throw new IllegalArgumentException("Unknown query variable: " + name);
        }
        this.setVar(varId, entityId);
    }

    public int findVar(String name) {
        MemorySegment querySeg = ecs_iter_t.query(this.iterSeg);
        if (querySeg == null || querySeg.address() == 0) {
            return -1;
        }
        try (Arena tempArena = Arena.ofConfined()) {
            return flecs_h.ecs_query_find_var(querySeg, tempArena.allocateFrom(name));
        }
    }

    public void destruct() {
        if (this.iterSeg.address() == 0) {
            return;
        }
        flecs_h.ecs_iter_fini(this.iterSeg);
        this.iterSeg = MemorySegment.NULL;
    }
}