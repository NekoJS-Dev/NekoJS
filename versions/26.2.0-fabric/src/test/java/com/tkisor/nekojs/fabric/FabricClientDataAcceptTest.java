package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.network.ClientDataSyncPacket;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataStore;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies ordinary script data acceptance at the Fabric handler that runs on the client thread.
 */
class FabricClientDataAcceptTest {

    @AfterEach
    void cleanStore() {
        ClientDataStore.SHARED.clear();
    }

    private static void accept(String key, String json) throws Exception {
        Class<?> clientOnly = Class.forName(FabricPlayNetwork.class.getName() + "$ClientOnly");
        Method method = clientOnly.getDeclaredMethod("acceptClientData",
                ClientDataSyncPacket.class, PacketSender.class);
        method.setAccessible(true);
        // The sender identifies the active session for packets on the reserved stage channel.
        method.invoke(null, new ClientDataSyncPacket(key, json), null);
    }

    @Test
    void validJsonWritesTheSharedStore() throws Exception {
        accept("hud:mana", "{\"cur\":12}");
        assertEquals(Map.of("cur", 12L), ClientDataStore.SHARED.get("hud:mana"));
    }

    @Test
    void malformedJsonIsDroppedWithoutThrowingOrWriting() throws Exception {
        assertDoesNotThrow(() -> accept("hud:broken", "{\"cur\": "));
        assertFalse(ClientDataStore.SHARED.has("hud:broken"), "malformed JSON must be discarded");

        // A bad packet does not break the main-thread task chain: later packets still get written.
        accept("hud:ok", "7");
        assertEquals(7L, ClientDataStore.SHARED.get("hud:ok"));
    }

    @Test
    void sameKeyOverwritesAndNullValueKeepsTheSlot() throws Exception {
        accept("hud:mana", "1");
        accept("hud:mana", "2");
        assertEquals(2L, ClientDataStore.SHARED.get("hud:mana"), "same key: last write wins (v1 semantics)");
        accept("hud:nil", "null");
        assertNull(ClientDataStore.SHARED.get("hud:nil"), "JSON null reads back as null");
        assertEquals(2, ClientDataStore.SHARED.size(), "JSON null still occupies its key");
    }
}
