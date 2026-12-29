package io.github.elebras1.flecs.component;

import io.github.elebras1.flecs.annotation.Component;
import io.github.elebras1.flecs.annotation.FixedArray;

@Component
public record Convoy(byte priority, Movement movement, @FixedArray(length = 2) Position[] waypoints, Owner owner) {
}
