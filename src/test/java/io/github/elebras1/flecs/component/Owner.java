package io.github.elebras1.flecs.component;

import io.github.elebras1.flecs.annotation.Component;
import io.github.elebras1.flecs.annotation.EntityId;
import io.github.elebras1.flecs.annotation.FixedArray;

@Component
public record Owner(@EntityId long value, @EntityId @FixedArray(length = 2) long[] previous, long count) {
}
