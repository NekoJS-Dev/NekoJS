package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;
import com.tkisor.nekojs.api.stage.StageHandle;

/// Cross-platform extension specification for `Player`, required on every loader and Minecraft
/// version.
///
/// Each platform's `PlayerExtension` must `extends PlayerSpec` and override each `neko$` method
/// with its own `default` implementation. The `default` bodies in this interface throw
/// [UnsupportedOperationException], so an extension that misses a method fails at runtime, and
/// `SpecCoverageProcessor` reports it at compile time.
///
/// **Semantics that must not change:**
/// - [#neko$addXpLevels(int)] adds levels, not experience points. NeoForge/Fabric implement
///   `giveExperienceLevels`, Cleanroom implements `addExperienceLevel`.
/// - [#neko$addXpPoints(int)] adds experience points, not levels. NeoForge/Fabric implement
///   `giveExperiencePoints`, Cleanroom implements `addExperience`.
///
/// There is no combined `neko$addXp(int)` because the name means different things across versions
/// (modern = Levels, Cleanroom = Points).
///
/// **Excluded methods:** the following are **not** in this spec because their zero-argument names
/// collide with native `Player` methods; Graal cannot dispatch such a call and throws "Multiple
/// applicable overloads":
/// - `isCreative()`: platforms already have a native zero-argument `isCreative()` with the same
///   behavior, so JS calls that directly.
/// - `sendMessage(Object)`: Cleanroom has a native `sendMessage(ITextComponent)`, which collides at
///   zero arguments.
///
/// **Parameter types:** `give(Object)` takes the platform-native `ItemStack` and Graal converts it
/// on the JS side. The spec names no MC types to stay within the `common` constraints.
@RemapByPrefix("neko$")
@PlatformAvailability
public interface PlayerSpec {

    /** Returns whether this player is a server operator. */
    default boolean neko$isOp() {
        throw new UnsupportedOperationException("PlayerSpec.neko$isOp not implemented");
    }

    /** Gives an item to the player's inventory (drops if full). The argument is a platform-native ItemStack. */
    default void neko$give(Object stack) {
        throw new UnsupportedOperationException("PlayerSpec.neko$give not implemented");
    }

    /** Sets the game mode: survival, creative, adventure, or spectator. */
    default void neko$setGamemode(String gamemode) {
        throw new UnsupportedOperationException("PlayerSpec.neko$setGamemode not implemented");
    }

    /** Returns the current game mode name. */
    default String neko$getGamemode() {
        throw new UnsupportedOperationException("PlayerSpec.neko$getGamemode not implemented");
    }

    /** Adds experience [Levels] (not points). Platforms must implement this as adding levels. */
    default void neko$addXpLevels(int levels) {
        throw new UnsupportedOperationException("PlayerSpec.neko$addXpLevels not implemented");
    }

    /** Adds experience [Points] (not levels). Platforms must implement this as adding experience points. */
    default void neko$addXpPoints(int points) {
        throw new UnsupportedOperationException("PlayerSpec.neko$addXpPoints not implemented");
    }

    /** Returns the current experience level. */
    default int neko$getXpLevel() {
        throw new UnsupportedOperationException("PlayerSpec.neko$getXpLevel not implemented");
    }

    /** Sets the experience level. */
    default void neko$setXpLevel(int level) {
        throw new UnsupportedOperationException("PlayerSpec.neko$setXpLevel not implemented");
    }

    /** Kicks the player. 'reason' accepts a String or a platform-native Component. */
    default void neko$kick(Object reason) {
        throw new UnsupportedOperationException("PlayerSpec.neko$kick not implemented");
    }

    /** Returns the stage handle attached to this player. */
    default StageHandle neko$getStages() {
        throw new UnsupportedOperationException("PlayerSpec.neko$getStages not implemented");
    }
}
