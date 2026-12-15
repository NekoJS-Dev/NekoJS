package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Shared contract for each loader's `EntityExtension`. Scripts use `getRegistryId()`
/// for the entity type because the native `getId()` returns a numeric ID. Coordinate
/// getters are native too; duplicating those signatures would make dispatch ambiguous.
///
/// [#neko$getLevel()] returns `Object` to keep Minecraft types out of `common`.
@RemapByPrefix("neko$")
@PlatformAvailability
public interface EntitySpec {

    /// The level containing the entity.
    default Object neko$getLevel() {
        throw new UnsupportedOperationException("EntitySpec.neko$getLevel not implemented");
    }

    /// Kills the entity on the server and returns `false` on the client.
    default boolean neko$kill() {
        throw new UnsupportedOperationException("EntitySpec.neko$kill not implemented");
    }

    /** Teleports the entity to the given coordinates in the same world. */
    default void neko$teleport(double x, double y, double z) {
        throw new UnsupportedOperationException("EntitySpec.neko$teleport not implemented");
    }

    /// Discards the entity without killing it.
    default void neko$remove() {
        throw new UnsupportedOperationException("EntitySpec.neko$remove not implemented");
    }
}
