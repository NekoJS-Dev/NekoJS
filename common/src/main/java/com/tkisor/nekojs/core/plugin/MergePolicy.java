package com.tkisor.nekojs.core.plugin;

import org.slf4j.Logger;

/// Merge policy utility for keyed extension-point accumulators, with three tiers:
/// `firstWin` (the first contribution for a key wins, plus a warning), `overrideWarn` (the new
/// value replaces the old one, plus a warning), and `failFast` (a duplicate key throws
/// immediately).
///
/// A keyed accumulator owns its policy tier and calls [#resolveDuplicate] when a second
/// contribution arrives for the same key; the policy decides whether the old or the new value wins.
public final class MergePolicy {

    /// Identifies one of the three keyed-conflict tiers.
    public enum Tier {
        FIRST_WIN, OVERRIDE_WARN, FAIL_FAST
    }

    private final Tier tier;

    private MergePolicy(Tier tier) {
        this.tier = tier;
    }

    /// The first contribution for a key wins; later ones are ignored with a warning (for example
    /// `node_modules`).
    public static MergePolicy firstWin() {
        return new MergePolicy(Tier.FIRST_WIN);
    }

    /// The new value replaces the old one for the same key, with a warning: the later declaration
    /// wins.
    public static MergePolicy overrideWarn() {
        return new MergePolicy(Tier.OVERRIDE_WARN);
    }

    /// A duplicate key throws immediately (for example `recipe_namespaces`).
    public static MergePolicy failFast() {
        return new MergePolicy(Tier.FAIL_FAST);
    }

    public Tier tier() {
        return tier;
    }

    /// Decides a conflict in a keyed accumulator: called when a second contribution arrives for
    /// the same key.
    ///
    /// @param pointId     extension point id, for diagnostics
    /// @param contributor who contributed (owner id or plugin class name), for diagnostics
    /// @param key         the conflicting key
    /// @param logger      warning output
    /// @return `true` keeps the new value (override), `false` keeps the old one (first win)
    /// @throws IllegalArgumentException thrown in the `failFast` tier
    public boolean resolveDuplicate(Object pointId, String contributor, String key, Logger logger) {
        return switch (tier) {
            case FIRST_WIN -> {
                logger.warn("Plugin extension point '{}' key '{}' already registered by a higher-priority "
                        + "plugin; ignoring duplicate from '{}' (firstWin)", pointId, key, contributor);
                yield false;
            }
            case OVERRIDE_WARN -> {
                logger.warn("Plugin extension point '{}' key '{}' overridden by '{}' (overrideWarn)",
                        pointId, key, contributor);
                yield true;
            }
            case FAIL_FAST -> throw new IllegalArgumentException(
                    "Plugin extension point '" + pointId + "' conflict on key '" + key
                            + "' from '" + contributor + "' (failFast). Possible plugin conflict.");
        };
    }

    @Override
    public String toString() {
        return switch (tier) {
            case FIRST_WIN -> "firstWin";
            case OVERRIDE_WARN -> "overrideWarn";
            case FAIL_FAST -> "failFast";
        };
    }
}
