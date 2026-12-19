package io.github.elebras1.flecs.component;

import io.github.elebras1.flecs.annotation.Component;

@Component
public record Movement(long value, Color color) {

    public Movement(long value) {
        this(value, Color.RED);
    }
}
