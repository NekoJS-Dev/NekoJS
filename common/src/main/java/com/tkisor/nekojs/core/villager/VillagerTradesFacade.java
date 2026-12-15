package com.tkisor.nekojs.core.villager;

import graal.graalvm.polyglot.Context;

/// Provides the `VillagerTrades` binding with the trade state installed by the platform.
/// The runtime root owns the state's lifecycle.
public final class VillagerTradesFacade {

    private static volatile VillagerTradeDomainState state;

    private VillagerTradesFacade() {
    }

    /** Installs (or replaces) the domain state of the assembling platform. */
    public static void install(VillagerTradeDomainState domainState) {
        if (domainState == null) {
            throw new NullPointerException("domainState");
        }
        state = domainState;
    }

    /** Removes {@code expected} if it is still installed (root close / test teardown). */
    public static void uninstall(VillagerTradeDomainState expected) {
        if (expected != null && state == expected) {
            state = null;
        }
    }

    /// Returns the installed state, or `null` if none is installed.
    public static VillagerTradeDomainState stateOrNull() {
        return state;
    }

    /// Returns a generation-bound view rather than the live registry, or an explicit
    /// unavailable result if the platform has not installed a trade adapter.
    public static VillagerTradeQuerySurface query(Context context) {
        VillagerTradeDomainState installed = state;
        if (installed == null) {
            return VillagerTradeQuerySurface.unavailable(unavailableReason());
        }
        return installed.query(context);
    }

    /** Explicit unavailability message for nodes without a villager trade adapter. */
    public static String unavailableReason() {
        return "villager trade registry mutation is unavailable on this node"
                + " (no platform/version adapter is installed; this is not a silent no-op)";
    }
}
