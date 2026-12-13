package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;
import com.tkisor.nekojs.api.stage.StageHandle;

/// Each platform's `PlayerExtension` must override every `neko$` method.
/// `SpecCoverageProcessor` checks these overrides at compile time; the defaults
/// throw [UnsupportedOperationException]. Script names must not conflict with
/// native `Player` methods.
///
/// Keep [#neko$addXpLevels(int)] and [#neko$addXpPoints(int)] separate:
/// the same number of points can represent different fractions of a level.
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

    /// Adds whole experience levels.
    default void neko$addXpLevels(int levels) {
        throw new UnsupportedOperationException("PlayerSpec.neko$addXpLevels not implemented");
    }

    /// Adds individual experience points.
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
