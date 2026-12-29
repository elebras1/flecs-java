package io.github.elebras1.flecs.internal;

import io.github.elebras1.flecs.*;
import io.github.elebras1.flecs.collection.ClassLongMap;
import io.github.elebras1.flecs.collection.LongClassMap;
import io.github.elebras1.flecs.collection.LongObjectMap;
import io.github.elebras1.flecs.Flecs;

import java.lang.foreign.Arena;
import java.lang.foreign.GroupLayout;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemoryLayout.PathElement;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SequenceLayout;
import java.lang.foreign.ValueLayout;
import java.util.List;

public class ComponentRegistry {

    private final MemorySegment worldSeg;
    private final ClassLongMap componentIds;
    private final LongClassMap componentClasses;
    private final LongObjectMap<Component<?>> components;
    private final long[] componentIdsByIndex;

    public ComponentRegistry(MemorySegment worldSeg) {
        this.worldSeg = worldSeg;
        this.componentIds = new ClassLongMap(ComponentMap.size());
        this.componentClasses = new LongClassMap(ComponentMap.size());
        this.components = new LongObjectMap<>(ComponentMap.size());
        this.componentIdsByIndex = new long[ComponentMap.size()];
        this.registerBuiltins();
    }

    private void registerBuiltins() {
        this.registerBuiltin(FlecsComponent.class, flecs_h.FLECS_IDEcsComponentID_(), FlecsComponentComponent.getInstance());
        this.registerBuiltin(FlecsParent.class, flecs_h.FLECS_IDEcsParentID_(), FlecsParentComponent.getInstance());
        this.registerBuiltin(Rest.class, flecs_h.FLECS_IDEcsRestID_(), RestComponent.getInstance());
    }

    private void registerBuiltin(Class<?> componentClass, long componentId, Component<?> component) {
        this.cacheComponentId(componentClass, componentId);
        this.componentClasses.put(componentId, componentClass);
        this.components.put(componentId, component);
    }

    private void cacheComponentId(Class<?> componentClass, long componentId) {
        this.componentIds.put(componentClass, componentId);
        int index = ComponentMap.getIndex(componentClass);
        if (index >= 0) {
            this.componentIdsByIndex[index] = componentId;
        }
    }

    public long ensureEntity(Class<?> componentClass) {
        long existingId = this.tryGetComponentId(componentClass);
        if (existingId != -1) {
            return existingId;
        }

        if (componentClass.isEnum()) {
            return this.registerEnumClass(componentClass);
        }

        Component<?> component = this.getComponentInstance(componentClass);
        if (component == null) {
            throw new IllegalArgumentException("Component class in the argument is not a component : " + componentClass.getName());
        }

        if (component.size() != 0) {
            return this.register(componentClass);
        }

        String simpleName = componentClass.getSimpleName();
        String symbol = componentClass.getName();

        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment symbolSegment = tempArena.allocateFrom(symbol);
            long entityId = flecs_h.ecs_lookup_symbol(this.worldSeg, symbolSegment, false, false);

            if (entityId == 0) {
                MemorySegment nameSegment = tempArena.allocateFrom(simpleName);

                MemorySegment entityDesc = ecs_entity_desc_t.allocate(tempArena);
                ecs_entity_desc_t.name(entityDesc, nameSegment);
                ecs_entity_desc_t.symbol(entityDesc, symbolSegment);
                ecs_entity_desc_t.use_low_id(entityDesc, true);
                long scope = flecs_h.ecs_get_scope(this.worldSeg);
                ecs_entity_desc_t.parent(entityDesc, scope);

                entityId = flecs_h.ecs_entity_init(this.worldSeg, entityDesc);
                if (scope != 0) {
                    flecs_h.ecs_add_id(this.worldSeg, entityId, flecs_h.ecs_make_pair(Flecs.ChildOf, scope));
                }
            }

            this.cacheComponentId(componentClass, entityId);
            this.componentClasses.put(entityId, componentClass);
            return entityId;
        }
    }

    public <T> long register(Class<T> componentClass) {
        long existingId = this.tryGetComponentId(componentClass);
        if (existingId != -1) {
            return existingId;
        }

        if (componentClass.isEnum()) {
            return this.registerEnumClass(componentClass);
        }

        Component<T> component = this.getComponentInstance(componentClass);
        if (component == null) {
            throw new IllegalArgumentException("Component class in the argument is not a component : " + componentClass.getName());
        }

        this.registerEnumMembers(component);

        String simpleName = componentClass.getSimpleName();
        String symbol = componentClass.getName();

        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment symbolSegment = tempArena.allocateFrom(symbol);

            long componentId = flecs_h.ecs_lookup_symbol(this.worldSeg, symbolSegment, false, false);

            if (componentId == 0) {
                MemorySegment nameSegment = tempArena.allocateFrom(simpleName);

                MemorySegment entityDesc = ecs_entity_desc_t.allocate(tempArena);
                ecs_entity_desc_t.name(entityDesc, nameSegment);
                ecs_entity_desc_t.symbol(entityDesc, symbolSegment);
                ecs_entity_desc_t.use_low_id(entityDesc, true);
                long scope = flecs_h.ecs_get_scope(this.worldSeg);
                ecs_entity_desc_t.parent(entityDesc, scope);

                long entityId = flecs_h.ecs_entity_init(this.worldSeg, entityDesc);
                if (scope != 0) {
                    flecs_h.ecs_add_id(this.worldSeg, entityId, flecs_h.ecs_make_pair(Flecs.ChildOf, scope));
                }

                MemorySegment componentDesc = ecs_component_desc_t.allocate(tempArena);
                ecs_component_desc_t.entity(componentDesc, entityId);

                MemorySegment typeInfo = ecs_component_desc_t.type(componentDesc);
                ecs_type_info_t.size(typeInfo, (int) component.size());
                ecs_type_info_t.alignment(typeInfo, component.size() == 0 ? 0 : (int) component.alignment());

                componentId = flecs_h.ecs_component_init(this.worldSeg, componentDesc);

                if (componentId == 0) {
                    throw new IllegalStateException("Failed to register component: " + symbol);
                }

                this.registerReflectionData(tempArena, componentId, component);
            } else if (!flecs_h.ecs_has_id(this.worldSeg, componentId, flecs_h.FLECS_IDEcsComponentID_())) {
                MemorySegment componentDesc = ecs_component_desc_t.allocate(tempArena);
                ecs_component_desc_t.entity(componentDesc, componentId);

                MemorySegment typeInfo = ecs_component_desc_t.type(componentDesc);
                ecs_type_info_t.size(typeInfo, (int) component.size());
                ecs_type_info_t.alignment(typeInfo, component.size() == 0 ? 0 : (int) component.alignment());

                componentId = flecs_h.ecs_component_init(this.worldSeg, componentDesc);

                if (componentId == 0) {
                    throw new IllegalStateException("Failed to register component: " + symbol);
                }

                this.registerReflectionData(tempArena, componentId, component);
            }

            this.cacheComponentId(componentClass, componentId);
            this.componentClasses.put(componentId, componentClass);
            return componentId;
        }
    }

    private void registerReflectionData(Arena tempArena, long componentId, Component<?> component) {
        if (!(component.layout() instanceof GroupLayout group)) {
            return;
        }

        List<MemoryLayout> memberLayouts = group.memberLayouts().stream().filter(memoryLayout -> memoryLayout.name().isPresent()).toList();
        if (memberLayouts.isEmpty()) {
            return;
        }

        MemorySegment structDesc = ecs_struct_desc_t.allocate(tempArena);
        ecs_struct_desc_t.entity(structDesc, componentId);
        ecs_struct_desc_t.create_member_entities(structDesc, true);

        MemorySegment members = ecs_struct_desc_t.members(structDesc);
        long memberDescSize = ecs_member_t.sizeof();
        int describedCount = Math.min(memberLayouts.size(), flecs_h.ECS_MEMBER_DESC_CACHE_SIZE());

        for (int i = 0; i < describedCount; i++) {
            MemoryLayout member = memberLayouts.get(i);
            String fieldName = member.name().get();
            MemorySegment memberDesc = members.asSlice(i * memberDescSize, memberDescSize);
            ecs_member_t.name(memberDesc, tempArena.allocateFrom(fieldName));
            ecs_member_t.type(memberDesc, memberType(component, member));
            ecs_member_t.count(memberDesc, memberCount(member));
            ecs_member_t.offset(memberDesc, (int) group.byteOffset(PathElement.groupElement(fieldName)));
            ecs_member_t.use_offset(memberDesc, true);
        }

        long structId = flecs_h.ecs_struct_init(this.worldSeg, structDesc);
        if (structId == 0) {
            throw new IllegalStateException("Failed to register reflection data for component id: " + componentId);
        }

        MemorySegment separator = tempArena.allocateFrom(".");
        MemorySegment memberValue = EcsMember.allocate(tempArena);
        for (int i = describedCount; i < memberLayouts.size(); i++) {
            MemoryLayout member = memberLayouts.get(i);
            String fieldName = member.name().get();
            long memberEntity = flecs_h.ecs_new_from_path_w_sep(this.worldSeg, componentId, tempArena.allocateFrom(fieldName), separator, MemorySegment.NULL);
            EcsMember.type(memberValue, memberType(component, member));
            EcsMember.count(memberValue, memberCount(member));
            EcsMember.offset(memberValue, (int) group.byteOffset(PathElement.groupElement(fieldName)));
            EcsMember.use_offset(memberValue, true);
            flecs_h.ecs_set_id(this.worldSeg, memberEntity, flecs_h.FLECS_IDEcsMemberID_(), EcsMember.sizeof(), memberValue);
        }
    }

    private void registerEnumMembers(Component<?> component) {
        if (!(component.layout() instanceof GroupLayout group)) {
            return;
        }
        for (MemoryLayout member : group.memberLayouts()) {
            if (member.name().isEmpty()) {
                continue;
            }
            Class<? extends Enum<?>> enumClass = component.enumClass(member.name().get());
            if (enumClass != null) {
                this.registerEnum(enumClass);
            }
        }
    }

    private long memberType(Component<?> component, MemoryLayout member) {
        String memberName = member.name().get();
        if (component.isEntityId(memberName)) {
            return flecs_h.FLECS_IDecs_entity_tID_();
        }
        Class<?> nestedClass = component.nestedComponentClass(memberName);
        if (nestedClass != null) {
            return this.getComponentId(nestedClass);
        }
        Class<? extends Enum<?>> enumClass = component.enumClass(memberName);
        if (enumClass != null) {
            return this.registerEnum(enumClass);
        }
        return resolveFlecsPrimitive(member instanceof SequenceLayout sequenceLayout ? sequenceLayout.elementLayout() : member);
    }

    private static int memberCount(MemoryLayout member) {
        return member instanceof SequenceLayout sequenceLayout ? (int) sequenceLayout.elementCount() : 0;
    }

    @SuppressWarnings("unchecked")
    private long registerEnumClass(Class<?> enumClass) {
        return this.registerEnum((Class<? extends Enum<?>>) enumClass);
    }

    public long registerEnum(Class<? extends Enum<?>> enumClass) {
        long existingId = this.tryGetComponentId(enumClass);
        if (existingId != -1) {
            return existingId;
        }

        Enum<?>[] constants = enumClass.getEnumConstants();
        String simpleName = enumClass.getSimpleName();
        String symbol = enumClass.getName();

        try (Arena tempArena = Arena.ofConfined()) {
            MemorySegment symbolSegment = tempArena.allocateFrom(symbol);

            MemorySegment entityDesc = ecs_entity_desc_t.allocate(tempArena);
            ecs_entity_desc_t.name(entityDesc, tempArena.allocateFrom(simpleName));
            ecs_entity_desc_t.symbol(entityDesc, symbolSegment);
            ecs_entity_desc_t.use_low_id(entityDesc, true);

            long enumId = flecs_h.ecs_entity_init(this.worldSeg, entityDesc);

            MemorySegment enumDesc = ecs_enum_desc_t.allocate(tempArena);
            ecs_enum_desc_t.entity(enumDesc, enumId);
            ecs_enum_desc_t.underlying_type(enumDesc, flecs_h.FLECS_IDecs_i32_tID_());

            int describedCount = Math.min(constants.length, flecs_h.ECS_MEMBER_DESC_CACHE_SIZE());
            for (int i = 0; i < describedCount; i++) {
                MemorySegment constDesc = ecs_enum_desc_t.constants(enumDesc, i);
                ecs_enum_constant_t.name(constDesc, tempArena.allocateFrom(constants[i].name()));
                ecs_enum_constant_t.value(constDesc, constants[i].ordinal());
            }

            long resultId = flecs_h.ecs_enum_init(this.worldSeg, enumDesc);
            if (resultId == 0) {
                throw new IllegalStateException("Failed to register enum: " + symbol);
            }

            MemorySegment constantDesc = ecs_entity_desc_t.allocate(tempArena);
            ecs_entity_desc_t.parent(constantDesc, resultId);
            MemorySegment constantValue = tempArena.allocate(ValueLayout.JAVA_INT);
            long constantPair = flecs_h.ecs_make_pair(Flecs.Constant, flecs_h.FLECS_IDecs_i32_tID_());
            for (int i = describedCount; i < constants.length; i++) {
                ecs_entity_desc_t.name(constantDesc, tempArena.allocateFrom(constants[i].name()));
                long constantId = flecs_h.ecs_entity_init(this.worldSeg, constantDesc);
                constantValue.set(ValueLayout.JAVA_INT, 0, constants[i].ordinal());
                flecs_h.ecs_set_id(this.worldSeg, constantId, constantPair, Integer.BYTES, constantValue);
            }

            this.cacheComponentId(enumClass, resultId);
            this.componentClasses.put(resultId, enumClass);
            return resultId;
        }
    }

    public <E extends Enum<E>> long getOrLookupConstant(Class<E> enumClass, long enumId, E constant) {
        try (Arena tempArena = Arena.ofConfined()) {
            long constantId = flecs_h.ecs_lookup_child(this.worldSeg, enumId,
                tempArena.allocateFrom(constant.name()));
            if (constantId != 0) {
                return constantId;
            }
        }
        throw new IllegalArgumentException("Unknown enum constant: " + constant.name() + " on " + enumClass.getName());
    }

    public <T> long getComponentId(Class<T> componentClass) {
        long id = this.tryGetComponentId(componentClass);

        if (id <= 0) {
            id = componentClass.isEnum()
                    ? this.registerEnumClass(componentClass)
                    : this.register(componentClass);
        }

        return id;
    }

    public long getComponentId(int index, Class<?> componentClass) {
        if (index >= 0) {
            long id = this.componentIdsByIndex[index];
            if (id > 0) {
                return id;
            }
        }
        return this.getComponentId(componentClass);
    }

    private long tryGetComponentId(Class<?> componentClass) {
        int index = ComponentMap.getIndex(componentClass);
        if (index >= 0) {
            long id = this.componentIdsByIndex[index];
            if (id > 0) {
                return id;
            }
        }
        return this.componentIds.get(componentClass);
    }

    @SuppressWarnings("unchecked")
    public <T> Component<T> getComponent(Class<T> componentClass) {
        Component<T> component = ComponentMap.getInstance(componentClass);
        if (component != null) {
            return component;
        }

        long componentId = this.componentIds.get(componentClass);
        if (componentId > 0) {
            return (Component<T>) this.components.get(componentId);
        }

        return null;
    }

    @SuppressWarnings("unchecked")
    public <T> Component<T> getComponent(int index, Class<T> componentClass) {
        if (index >= 0) {
            Component<T> component = ComponentMap.getInstanceByIndex(index);
            if (component != null) {
                return component;
            }
        }
        return this.getComponent(componentClass);
    }

    @SuppressWarnings("unchecked")
    public <T> Component<T> getComponentById(long componentId) {
        Component<T> component = (Component<T>) this.components.get(componentId);
        if(component == null) {
            return this.getAndCacheComponentInstance(componentId);
        }

        return component;
    }

    public Class<?> getComponentClassById(long componentId) {
        Class<?> componentClass = this.componentClasses.get(componentId);
        if(componentClass == null) {
            throw new IllegalArgumentException("Unknown component ID: " + componentId);
        }
        return componentClass;
    }

    @SuppressWarnings("unchecked")
    private <T> Component<T> getAndCacheComponentInstance(long componentId) {
        Class<?> rawClass = this.componentClasses.get(componentId);
        if (rawClass == null) {
            throw new IllegalArgumentException("Unknown component ID: " + componentId);
        }

        Class<T> componentClass = (Class<T>) rawClass;
        Component<T> component = this.getComponentInstance(componentClass);

        this.components.put(componentId, component);
        return component;
    }

    private <T> Component<T> getComponentInstance(Class<T> componentClass) {
        return ComponentMap.getInstance(componentClass);
    }

    private static long resolveFlecsPrimitive(MemoryLayout elementLayout) {
        return switch (elementLayout) {
            case ValueLayout.OfBoolean _ -> flecs_h.FLECS_IDecs_bool_tID_();
            case ValueLayout.OfByte _ -> flecs_h.FLECS_IDecs_i8_tID_();
            case ValueLayout.OfChar _ -> flecs_h.FLECS_IDecs_u16_tID_();
            case ValueLayout.OfShort _ -> flecs_h.FLECS_IDecs_i16_tID_();
            case ValueLayout.OfInt _ -> flecs_h.FLECS_IDecs_i32_tID_();
            case ValueLayout.OfLong _ -> flecs_h.FLECS_IDecs_i64_tID_();
            case ValueLayout.OfFloat _ -> flecs_h.FLECS_IDecs_f32_tID_();
            case ValueLayout.OfDouble _ -> flecs_h.FLECS_IDecs_f64_tID_();
            default -> throw new IllegalStateException("Unsupported member layout for flecs reflection: " + elementLayout);
        };
    }
}