package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.network.PlayPacketDispatchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Checks that the Fabric payload registry rejects a second server registration in the test JVM.
class FabricNetworkRegistrationOnceTest {

    /// Restore the no-op dispatcher after registration installs a real global dispatcher.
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
