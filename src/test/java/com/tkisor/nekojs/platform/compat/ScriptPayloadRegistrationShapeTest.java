//? if neoforge {
//? if >=26 {
package com.tkisor.nekojs.platform.compat;

import com.tkisor.nekojs.bindings.event.NetworkEvents;
import com.tkisor.nekojs.network.NekoScriptPayload;
import com.tkisor.nekojs.network.NetworkMessageHandler;
import com.tkisor.nekojs.wrapper.network.NetworkDataEventJS;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import com.tkisor.nekojs.api.event.DispatchEventBus;
import com.tkisor.nekojs.api.event.EventListenerToken;
import java.util.function.Supplier;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.extensions.ICommonPacketListener;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/// Checks one bidirectional NeoForge script payload registration and both handlers'
/// use of `enqueueWork`. This fixture does not exercise a thread switch.
class ScriptPayloadRegistrationShapeTest {

    /// Captures bidirectional registrations without modifying the platform registry.
    static final class RecordingRegistrar extends PayloadRegistrar {
        record Bidirectional(String id, IPayloadHandler<?> serverHandler, IPayloadHandler<?> clientHandler) {}

        final List<Bidirectional> bidirectional = new ArrayList<>();

        RecordingRegistrar() {
            super("1");
        }

        @Override
        public <T extends CustomPacketPayload> PayloadRegistrar playBidirectional(
                CustomPacketPayload.Type<T> type,
                StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                IPayloadHandler<T> serverHandler,
                IPayloadHandler<T> clientHandler) {
            bidirectional.add(new Bidirectional(type.id().toString(), serverHandler, clientHandler));
            return this;
        }
    }

    /// Counts runnable submissions and executes them inline without a player.
    static final class ImmediateContext implements IPayloadContext {
        private final Connection connection;
        int enqueueWorkCalls;

        ImmediateContext(PacketFlow flow) {
            connection = new Connection(flow);
        }

        @Override
        public Connection connection() {
            return connection;
        }

        @Override
        public ICommonPacketListener listener() {
            throw new UnsupportedOperationException("not used by the script payload handler");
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
            return connection.getReceiving();
        }

        @Override
        public void handle(CustomPacketPayload payload) {
            throw new UnsupportedOperationException("not used by the script payload handler");
        }

        @Override
        public void finishCurrentTask(ConfigurationTask.Type type) {
            throw new UnsupportedOperationException("not used by the script payload handler");
        }
    }

    private DispatchEventBus<NetworkDataEventJS, String> serverBus;
    private final List<EventListenerToken<NetworkDataEventJS>> tokens =
            new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanup() {
        for (var token : tokens) {
            serverBus.unregister(token);
        }
        tokens.clear();
    }

    @SuppressWarnings("unchecked")
    private void listenOnServerBus(String channel, Runnable onEvent) {
        serverBus = (DispatchEventBus<NetworkDataEventJS, String>) NetworkEvents.SERVER.bus();
        tokens.add(serverBus.listen(channel, event -> onEvent.run()));
    }

    @Test
    void compatRegistersExactlyOneBidirectionalScriptPayload() {
        RecordingRegistrar registrar = new RecordingRegistrar();
        McPlatformCompat.get().registerScriptPayload(registrar);

        assertEquals(1, registrar.bidirectional.size(),
                "registerScriptPayload must register exactly one payload (once per loader init)");
        assertEquals("nekojs:script_payload", registrar.bidirectional.get(0).id(),
                "the script channel payload must keep its legacy wire id");
    }

    @Test
    @SuppressWarnings("unchecked")
    void registeredHandlersHopMainThreadThenRouteIntoOwnerBus() {
        RecordingRegistrar registrar = new RecordingRegistrar();
        McPlatformCompat.get().registerScriptPayload(registrar);
        RecordingRegistrar.Bidirectional registration = registrar.bidirectional.get(0);

        AtomicInteger serverHits = new AtomicInteger();
        listenOnServerBus("probe", serverHits::incrementAndGet);

        NekoScriptPayload payload = new NekoScriptPayload("probe", new CompoundTag());
        ImmediateContext server = new ImmediateContext(PacketFlow.SERVERBOUND);
        assertDoesNotThrow(() ->
                ((IPayloadHandler<NekoScriptPayload>) registration.serverHandler()).handle(payload, server));
        assertEquals(1, server.enqueueWorkCalls,
                "serverbound delivery must go through enqueueWork, not post on the network thread");
        assertEquals(1, serverHits.get(),
                "serverbound packet must reach the SERVER bus after the enqueueWork hop");

        // With no client listeners, clientbound delivery must still enqueue without hitting the server bus.
        ImmediateContext client = new ImmediateContext(PacketFlow.CLIENTBOUND);
        assertDoesNotThrow(() ->
                ((IPayloadHandler<NekoScriptPayload>) registration.clientHandler()).handle(payload, client));
        assertEquals(1, client.enqueueWorkCalls,
                "clientbound delivery must also go through enqueueWork");
        assertEquals(1, serverHits.get(), "clientbound handler must not touch the SERVER bus");
    }
}
//?}
//?}
