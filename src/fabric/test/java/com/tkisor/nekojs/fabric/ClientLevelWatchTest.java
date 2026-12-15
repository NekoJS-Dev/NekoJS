package com.tkisor.nekojs.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// [ClientLevelWatch] decides when to clear synchronized data:
///
/// - First join (`null` to level): keep data received during login.
/// - Dimension switch or disconnect: clear data from the previous level.
/// - Same level instance: no change.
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
        // pdata and clientData need independent watchers so neither consumes the other's transition.
        ClientLevelWatch pdataWatch = new ClientLevelWatch();
        ClientLevelWatch clientDataWatch = new ClientLevelWatch();
        pdataWatch.leftPreviousLevel(OVERWORLD);

        assertFalse(clientDataWatch.leftPreviousLevel(OVERWORLD),
                "the other domain's watch still sees this as its first join");
    }
}
