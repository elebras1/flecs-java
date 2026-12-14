package io.github.elebras1.flecs;

import io.github.elebras1.flecs.annotation.Component;
import io.github.elebras1.flecs.annotation.EntityId;

@Component
public record FlecsParent(@EntityId long value) {
}
