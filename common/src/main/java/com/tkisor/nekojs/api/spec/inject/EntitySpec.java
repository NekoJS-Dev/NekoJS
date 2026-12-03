package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Cross-platform extension interface for `Entity`, required on every loader and Minecraft version.
///
/// Each platform's `EntityExtension` must `extends EntitySpec`.
///
/// **Excluded to avoid collisions:** these methods are **not** in this spec because they collide
/// with a no-arg method of the same name on the native modern `Entity`, and Graal cannot dispatch
/// them:
/// - `getId()` — modern Minecraft has a native `int getId()`, while the neko version returns a
///   registry id string. Each platform renames it with `@Remap("getRegistryId")` to avoid the
///   collision.
/// - `getX()/getY()/getZ()` — modern Minecraft has a native no-arg `double getX()` with the same
///   behavior, so NeoForge and Fabric drop the injected neko version (JS calls the native one);
///   Cleanroom has no native getters, so it keeps the neko version.
///
/// [#neko$getLevel()] returns `Object` (NeoForge/Fabric return `Level`, Cleanroom returns `World`).
/// The spec names no concrete type because `common` must stay free of Minecraft classes. Neither
/// platform has a native `getLevel()` method (modern Minecraft uses `level()`, Cleanroom uses
/// `getEntityWorld()`), so there is no collision.
@RemapByPrefix("neko$")
@PlatformAvailability
public interface EntitySpec {

    /** Dimension the entity is in. NF returns Level, CR returns World. */
    default Object neko$getLevel() {
        throw new UnsupportedOperationException("EntitySpec.neko$getLevel not implemented");
    }

    /** Removes or kills the entity. NF calls kill(ServerLevel), CR calls setDead(). */
    default boolean neko$kill() {
        throw new UnsupportedOperationException("EntitySpec.neko$kill not implemented");
    }

    /** Teleports the entity to the given coordinates in the same world. */
    default void neko$teleport(double x, double y, double z) {
        throw new UnsupportedOperationException("EntitySpec.neko$teleport not implemented");
    }

    /** Removes the entity (like kill but returns void). NF calls discard(), CR calls setDead(). */
    default void neko$remove() {
        throw new UnsupportedOperationException("EntitySpec.neko$remove not implemented");
    }
}
