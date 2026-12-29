package io.github.elebras1.flecs.component;

import io.github.elebras1.flecs.annotation.Component;
import io.github.elebras1.flecs.annotation.FixedArray;

@Component
public record Palette(byte id, @FixedArray(length = 3) Color[] colors, short weight) {
}
