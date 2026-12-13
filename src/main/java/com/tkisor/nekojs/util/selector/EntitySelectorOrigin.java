package com.tkisor.nekojs.util.selector;

import net.minecraft.world.phys.Vec3;

import java.util.function.Function;

/// Captures the chosen coordinates while preserving anchor-relative unspecified axes.
final class EntitySelectorOrigin {
    private EntitySelectorOrigin() {}

    static Function<Vec3, Vec3> at(Double x, Double y, Double z) {
        if (x == null && y == null && z == null) return Function.identity();
        return anchor -> new Vec3(
                x == null ? anchor.x : x,
                y == null ? anchor.y : y,
                z == null ? anchor.z : z);
    }
}
