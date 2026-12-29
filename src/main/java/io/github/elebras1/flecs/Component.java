package io.github.elebras1.flecs;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;

public interface Component<T> {

    MemoryLayout layout();

    void write(MemorySegment segment, long offset, T data);

    T read(MemorySegment segment, long offset);

    T[] createArray(int size);

    default long size() {
        return layout().byteSize();
    }

    default long alignment() {
        return layout().byteAlignment();
    }

    default boolean isEntityId(String memberName) {
        return false;
    }

    default Class<? extends Enum<?>> enumClass(String memberName) {
        return null;
    }

    default Class<?> nestedComponentClass(String memberName) {
        return null;
    }
}