package com.tkisor.nekojs.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Fixture for the rule that data pushed on the first join is not wrongly cleared by the
/// enter-world hook. [ClientLevelWatch] is the Fabric-side guard that clears only when leaving an
/// old level: NeoForge hooks client level unload (which fires on disconnect and dimension change
/// but not on first join), whereas Fabric has no matching event and compares client level
/// instances instead.
///
/// The state machine:
/// - `null` to a level (first join): no clear, or freshly synced `pdata` / `clientData` would be wiped;
/// - level to level (dimension change) or level to `null` (disconnect): clear;
/// - same instance on repeated ticks: no-op.
class ClientLevelWatchTest {

    private static final Object OVERWORLD = new Object();
    private static final Object NETHER = new Object();

    @Test
    void firstJoinDoesNotReportLeftPreviousLevel() {
        ClientLevelWatch watch = new ClientLevelWatch();
        assertFalse(watch.leftPreviousLevel(null), "no level yet, nothing to leave");
        assertFalse(watch.leftPreviousLevel(OVERWORLD),
                "null→level is the first join: must NOT clear freshly synced data");
        assertFalse(watch.leftPreviousLevel(OVERWORLD), "same instance ticks are no-ops");
    }

    @Test
    void dimensionSwitchAndDisconnectReportLeftPreviousLevel() {
        ClientLevelWatch watch = new ClientLevelWatch();
        watch.leftPreviousLevel(OVERWORLD); // first join

        assertTrue(watch.leftPreviousLevel(NETHER), "level→level is a dimension switch: clear");
        assertFalse(watch.leftPreviousLevel(NETHER));
        assertTrue(watch.leftPreviousLevel(null), "level→null is a disconnect: clear");
        assertFalse(watch.leftPreviousLevel(null));
        assertFalse(watch.leftPreviousLevel(OVERWORLD), "re-joining after disconnect is a fresh join: no clear");
    }

    @Test
    void instancesAreIndependent() {
        // FabricPDataSync (pdata mirror) and FabricPlayNetwork (clientData store) each hold their own
        // guard, so they do not interfere: each domain consumes its own change sequence and does not
        // swallow the other's tick observation.
        ClientLevelWatch pdataWatch = new ClientLevelWatch();
        ClientLevelWatch clientDataWatch = new ClientLevelWatch();
        pdataWatch.leftPreviousLevel(OVERWORLD);

        assertFalse(clientDataWatch.leftPreviousLevel(OVERWORLD),
                "the other domain's watch still sees this as its first join");
    }
}
