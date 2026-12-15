package com.tkisor.nekojs.fabric;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings;
import com.tkisor.nekojs.network.ClientDataSyncPacket;
import com.tkisor.nekojs.network.PlayPacketDispatcher;
import com.tkisor.nekojs.network.PDataSyncPacket;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import com.tkisor.nekojs.network.ShowErrorListPacket;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataStore;
import com.tkisor.nekojs.wrapper.event.server.ModificationSyncWire;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import com.tkisor.nekojs.client.gui.ErrorDashboardScreens;
import com.tkisor.nekojs.network.NekoScriptPayload;
import com.tkisor.nekojs.network.NetworkMessageHandler;

import java.util.Objects;

/// Fabric bridge for play-phase networking: sets up the [PlayPacketDispatcher] send side and
/// registers the play payload types (the S2C sync packets and the bidirectional script channel) with
/// their receivers. The payload classes and wire format come from the shared tree.
///
/// Client-only networking hooks and types are isolated inside [ClientOnly] so loading
/// [FabricPlayNetwork] on a dedicated server never links client classes.
public final class FabricPlayNetwork {

    /// Sending to the whole server needs a server instance, and script threads have no context, so the
    /// current instance is held for the life of the server.
    private static volatile MinecraftServer currentServer;

    private FabricPlayNetwork() {}

    /// Server side: send-side setup plus S2C/C2S payload type registration (called from common init).
    public static void registerServer() {
        PayloadTypeRegistry.clientboundPlay().register(
                ClientDataSyncPacket.TYPE, ClientDataSyncPacket.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                ShowErrorListPacket.TYPE, ShowErrorListPacket.STREAM_CODEC);
        PlayPacketDispatchers.install(new FabricDispatcher());
        // Run script callbacks on the corresponding main thread before they access game objects.
        PayloadTypeRegistry.serverboundPlay().register(
                NekoScriptPayload.TYPE, NekoScriptPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                NekoScriptPayload.TYPE, NekoScriptPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(NekoScriptPayload.TYPE,
                (payload, context) -> context.server().execute(() ->
                        NetworkMessageHandler.postServerEvent(payload, context.player())));
        ServerLifecycleEvents.SERVER_STARTING.register(FabricPlayNetwork::bindServer);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (!FabricServerEventBindings.isStopDeferred(server)) releaseServer(server);
        });
    }

    private static synchronized void bindServer(MinecraftServer server) {
        currentServer = server;
    }

    public static synchronized void releaseServer(MinecraftServer server) {
        if (currentServer == server) currentServer = null;
    }

    /// Registers client receivers and clears connection state on disconnect.
    public static void registerClient() {
        ClientOnly.registerClient();
    }

    private static final class ClientOnly {

        private static StageClientSession stageClientSession;
        private static String syncedPlayerUuid;
        private static String syncedPlayerName;

        /// [ClientLevelWatch] ignores the first world join so data received during login survives.
        private static final ClientLevelWatch LEVEL_WATCH = new ClientLevelWatch();

        private ClientOnly() {}

        private static void registerClient() {
            ClientPlayNetworking.registerGlobalReceiver(ClientDataSyncPacket.TYPE, (payload, context) -> {
                var client = context.client();
                var sender = context.responseSender();
                client.execute(() -> acceptClientData(payload, sender));
            });
            ClientPlayNetworking.registerGlobalReceiver(ShowErrorListPacket.TYPE, (payload, context) ->
                    context.client().execute(() ->
                            ErrorDashboardScreens.showOrUpdate(
                                    payload.errors(), payload.openIfMissing())));
            ClientPlayNetworking.registerGlobalReceiver(NekoScriptPayload.TYPE, (payload, context) -> {
                var connection = context.player().connection.getConnection();
                context.client().execute(() -> NetworkMessageHandler.postClientEvent(payload, connection));
            });
            ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
                if (stageClientSession != null && stageClientSession.connection() != handler) clearClientStages();
                stageClientSession = new StageClientSession(handler, sender);
                if (client.player != null && client.player.connection == handler) {
                    syncLocalPlayer(client.player.getStringUUID(), client.player.getScoreboardName());
                }
            });
            ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
                ClientDataStore.SHARED.clear();
                client.execute(() -> closeClientSession(handler));
            });
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                /// Leaving a world can discard queued disconnect work before the next tick.
                if (stageClientSession != null && !stageClientSession.connection().getConnection().isConnected()) {
                    closeClientSession(stageClientSession.connection());
                }
                if (LEVEL_WATCH.leftPreviousLevel(client.level)) {
                    ClientDataStore.SHARED.clear();
                }
                if (stageClientSession != null && client.player != null
                        && client.player.connection == stageClientSession.connection()) {
                    syncLocalPlayer(client.player.getStringUUID(), client.player.getScoreboardName());
                    if (client.level != null) ClientStageMirror.SHARED.tickClient();
                }
            });
        }

        private static void closeClientSession(ClientPacketListener handler) {
            ModificationSyncWire.disconnectClient(handler.getConnection());
            if (stageClientSession == null || stageClientSession.connection() != handler) return;
            stageClientSession = null;
            clearClientStages();
        }

        private static void syncLocalPlayer(String uuid, String name) {
            if (Objects.equals(syncedPlayerUuid, uuid) && Objects.equals(syncedPlayerName, name)) {
                return;
            }
            syncedPlayerUuid = uuid;
            syncedPlayerName = name;
            ClientStageMirror.SHARED.setLocalPlayer(uuid, name);
        }

        private record StageClientSession(ClientPacketListener connection, PacketSender sender) {}

        private static void clearClientStages() {
            syncedPlayerUuid = null;
            syncedPlayerName = null;
            ClientStageMirror.SHARED.clear();
            StageWireProtocol.clearCachedSummary(ClientStageMirror.SHARED);
        }

        /// Parses incoming [ClientDataSyncPacket] payloads on the client main thread, routing
        /// reserved stage packets to [StageWireProtocol] and script data entries to
        /// [ClientDataStore#SHARED].
        private static void acceptClientData(ClientDataSyncPacket payload, PacketSender sender) {
            if (StageWireProtocol.CHANNEL_KEY.equals(payload.key())) {
                if (stageClientSession == null || stageClientSession.sender() != sender) return;
                try {
                    StageWireProtocol.applyOnClient(payload.json(), ClientStageMirror.SHARED);
                } catch (Exception e) {
                    NekoJS.LOGGER.warn("Discarding malformed client stage sync packet: {}", e.toString());
                }
                return;
            }
            try {
                JsonElement json = JsonParser.parseString(payload.json());
                ClientDataStore.SHARED.accept(payload.key(), json);
            } catch (Exception e) {
                NekoJS.LOGGER.warn("Discarding malformed client data packet for key {}: {}", payload.key(), e.toString());
            }
        }
    }

    private static final class FabricDispatcher implements PlayPacketDispatcher {

        @Override
        public void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
            if (ServerPlayNetworking.canSend(player, payload.type())) {
                ServerPlayNetworking.send(player, payload);
            }
        }

        @Override
        public void sendPData(Entity entity, boolean self, CustomPacketPayload payload, PDataSyncPacket fallback) {
            if (!(entity.level() instanceof ServerLevel)) return;
            if (self) {
                sendPDataTo((ServerPlayer) entity, payload, fallback);
            } else {
                for (ServerPlayer player : PlayerLookup.tracking(entity)) {
                    if (player != entity) sendPDataTo(player, payload, fallback);
                }
            }
        }

        private void sendPDataTo(ServerPlayer player, CustomPacketPayload payload, PDataSyncPacket fallback) {
            sendToPlayer(player, ServerPlayNetworking.canSend(player, payload.type()) ? payload : fallback);
        }

        @Override
        public void sendToAllPlayers(CustomPacketPayload payload) {
            MinecraftServer server = currentServer;
            if (server == null) {
                // A failed send must not break the script: when no server is running, drop the payload and warn.
                NekoJS.LOGGER.warn("No server is running; dropping broadcast of {}", payload.type().id());
                return;
            }
            for (ServerPlayer player : PlayerLookup.all(server)) {
                sendToPlayer(player, payload);
            }
        }

        @Override
        public void sendToPlayersTrackingEntityAndSelf(Entity entity, CustomPacketPayload payload) {
            if (!(entity.level() instanceof ServerLevel)) return;
            for (ServerPlayer player : PlayerLookup.tracking(entity)) {
                sendToPlayer(player, payload);
            }
            if (entity instanceof ServerPlayer self) {
                sendToPlayer(self, payload);
            }
        }
    }
}
