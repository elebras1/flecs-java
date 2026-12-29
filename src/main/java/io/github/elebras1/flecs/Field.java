package io.github.elebras1.flecs;

public class Field<T> {
    private long address;
    private int count;
    private final long componentSize;
    private long stride;
    private final Component<T> component;
    private final ComponentView componentView;
    private final ComponentMutView componentMutView;
    private boolean shared;

    Field(long address, int count, World world, Class<T> componentClass, boolean shared) {
        this.address = address;
        this.count = count;
        this.component = world.componentRegistry().getComponent(componentClass);
        this.componentSize = this.component.size();
        this.stride = this.componentSize;
        this.componentView = world.viewCache().getComponentView(componentClass);
        this.componentMutView = world.viewCache().getComponentMutView(componentClass);
        this.shared = shared;
    }

    long componentSize() {
        return this.componentSize;
    }

    void reset(long address, int count, boolean shared, long stride) {
        this.address = address;
        this.count = count;
        this.shared = shared;
        this.stride = stride;
    }

    public int count() {
        return this.count;
    }

    public T get(int i) {
        assert this.address != 0 : "Field is not set";
        assert i >= 0 && i < this.count : "Index " + i + " out of bounds";
        assert !this.shared || i == 0 : "Non-zero index invalid for shared field";

        long elementOffset = i * this.stride;
        return this.component.read(World.WHOLE_MEMORY, this.address + elementOffset);
    }

    @SuppressWarnings("unchecked")
    public <V extends ComponentView> V getView(int i) {
        assert this.address != 0 : "Field is not set";
        assert i >= 0 && i < this.count : "Index " + i + " out of bounds";
        assert !this.shared || i == 0 : "Non-zero index invalid for shared field";

        long elementOffset = i * this.stride;
        this.componentView.setBaseAddress(this.address + elementOffset);

        return (V) this.componentView;
    }

    @SuppressWarnings("unchecked")
    public <V extends ComponentMutView> V getMutView(int i) {
        assert this.address != 0 : "Field is not set";
        assert i >= 0 && i < this.count : "Index " + i + " out of bounds";
        assert !this.shared || i == 0 : "Non-zero index invalid for shared field";

        long elementOffset = i * this.stride;
        this.componentMutView.setBaseAddress(this.address + elementOffset);

        return (V) this.componentMutView;
    }

    public void set(int i, T componentData) {
        assert this.address != 0 : "Field is not set";
        assert i >= 0 && i < this.count : "Index " + i + " out of bounds";
        assert !this.shared || i == 0 : "Non-zero index invalid for shared field";

        long elementOffset = i * this.stride;
        this.component.write(World.WHOLE_MEMORY, this.address + elementOffset, componentData);
    }

    public void reset() {
        World.WHOLE_MEMORY.asSlice(this.address, this.count() * this.componentSize).fill((byte) 0);
    }
}
