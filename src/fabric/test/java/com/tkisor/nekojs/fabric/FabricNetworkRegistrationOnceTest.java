package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.network.PlayPacketDispatchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Fabric-side JVM fixture for the rule that a payload type can be registered only once.
/// [FabricPlayNetwork#registerServer()] registers its payload types, and a second registration of
/// the same payload type is rejected by Fabric API with [IllegalArgumentException], so duplicate
/// registration cannot happen silently. That `registerServer` is called once from the mod
/// entrypoint is pinned by `NetworkRegistrationSourceTraceTest` in the shared tree; the loader
/// contract guarantees the entrypoint fires once.
///
/// This test only touches Fabric API's static registry in the test JVM and does not start the game.
class FabricNetworkRegistrationOnceTest {

    /// `registerServer` installs a real `FabricDispatcher` into global `PlayPacketDispatchers`,
    /// so restore `NOOP` afterwards to leave no static wiring behind.
    @AfterEach
    void restoreNoopDispatcher() {
        PlayPacketDispatchers.install(PlayPacketDispatchers.NOOP);
    }

    @Test
    void secondRegisterServerIsRejectedByThePlatformAsDuplicate() {
        assertDoesNotThrow(FabricPlayNetwork::registerServer,
                "first registration from the loader init path must succeed");

        assertThrows(IllegalArgumentException.class, FabricPlayNetwork::registerServer,
                "re-registering the same payload types must be rejected loudly by fabric-api, "
                        + "so reload paths can never silently duplicate registrations");
    }
}
