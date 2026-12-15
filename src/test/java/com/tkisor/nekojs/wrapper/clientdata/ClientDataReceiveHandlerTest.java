//? if neoforge {
package com.tkisor.nekojs.wrapper.clientdata;

import com.tkisor.nekojs.network.ClientDataMessageHandler;
import com.tkisor.nekojs.network.ClientDataSyncPacket;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataStore;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.extensions.ICommonPacketListener;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that client data goes through the main-thread queue. Malformed JSON must
/// neither update the store nor prevent subsequent valid packets from being processed.
class ClientDataReceiveHandlerTest {

    /// Runs queued work inline so the test can inspect the store immediately.
    static final class ImmediateContext implements IPayloadContext {
        int enqueueWorkCalls;

        @Override
        public ICommonPacketListener listener() {
            throw new UnsupportedOperationException("not used by the client data handler");
        }

        @Override
        public Player player() {
            return null;
        }

        @Override
        public CompletableFuture<Void> enqueueWork(Runnable work) {
            enqueueWorkCalls++;
            work.run();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public <T> CompletableFuture<T> enqueueWork(Supplier<T> work) {
            return CompletableFuture.completedFuture(work.get());
        }

        @Override
        public PacketFlow flow() {
            return PacketFlow.CLIENTBOUND;
        }

        @Override
        public void handle(CustomPacketPayload payload) {
            throw new UnsupportedOperationException("not used by the client data handler");
        }

        @Override
        public void finishCurrentTask(ConfigurationTask.Type type) {
            throw new UnsupportedOperationException("not used by the client data handler");
        }
    }

    @AfterEach
    void cleanStore() {
        ClientDataStore.SHARED.clear();
    }

    @Test
    void validPacketHopsMainThreadThenWritesTheStore() {
        ImmediateContext context = new ImmediateContext();
        ClientDataMessageHandler.handleOnClient(
                new ClientDataSyncPacket("hud:mana", "{\"cur\":12}"), context);

        assertEquals(1, context.enqueueWorkCalls,
                "client data handling must go through the enqueueWork main-thread hop");
        assertEquals(Map.of("cur", 12L), ClientDataStore.SHARED.get("hud:mana"));
    }

    @Test
    void malformedJsonPacketIsDroppedWithoutThrowingOrWriting() {
        ImmediateContext context = new ImmediateContext();
        assertDoesNotThrow(() -> ClientDataMessageHandler.handleOnClient(
                new ClientDataSyncPacket("hud:broken", "{\"cur\":"), context));
        assertFalse(ClientDataStore.SHARED.has("hud:broken"),
                "malformed JSON must be discarded, not stored");

        ClientDataMessageHandler.handleOnClient(
                new ClientDataSyncPacket("hud:ok", "7"), context);
        assertEquals(7L, ClientDataStore.SHARED.get("hud:ok"));
    }

    @Test
    void jsonNullValueIsStoredAsNullSlot() {
        ImmediateContext context = new ImmediateContext();
        ClientDataMessageHandler.handleOnClient(
                new ClientDataSyncPacket("hud:nil", "null"), context);
        assertTrue(ClientDataStore.SHARED.has("hud:nil"), "JSON null occupies the key");
        assertNull(ClientDataStore.SHARED.get("hud:nil"), "and reads back as null");
    }
}
//?}
