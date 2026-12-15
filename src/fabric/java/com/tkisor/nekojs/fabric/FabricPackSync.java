package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.sync.PackSyncClient;
import com.tkisor.nekojs.core.pack.sync.PackSyncServer;
import com.tkisor.nekojs.core.pack.sync.SyncedPack;
import com.tkisor.nekojs.fabric.mixin.ServerCommonPacketListenerAccessor;
import com.tkisor.nekojs.network.PackBundlePayload;
import com.tkisor.nekojs.network.PackCacheExchange;
import com.tkisor.nekojs.network.PackHashListPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;

/// Pushes remote script packs during Fabric configuration after channel negotiation.
/// Before registry validation, the network receiver waits for main-thread pack checks,
/// subject to the [PackSyncClient] timeout. Trust or integrity rejection disconnects
/// the client with a reason. Queue the close after the current client task so the
/// network thread can resume before the client waits for it.
public final class FabricPackSync {

    private static final Logger LOGGER = LoggerFactory.getLogger("NekoJS-Fabric");

    private FabricPackSync() {}

    /** Server side: payload type registration plus the CONFIGURE configuration task (called from common
     * init). */
    public static void registerServer() {
        PayloadTypeRegistry.clientboundConfiguration().register(
                PackHashListPayload.TYPE, PackHashListPayload.STREAM_CODEC);
        PayloadTypeRegistry.clientboundConfiguration().register(
                PackBundlePayload.TYPE, PackBundlePayload.STREAM_CODEC);
        PayloadTypeRegistry.clientboundConfiguration().register(
                PackCacheExchange.Query.TYPE, PackCacheExchange.Query.STREAM_CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(
                PackCacheExchange.Reply.TYPE, PackCacheExchange.Reply.STREAM_CODEC);
        ServerConfigurationNetworking.registerGlobalReceiver(PackCacheExchange.Reply.TYPE, (reply, context) ->
                context.server().execute(() -> {
                    var handler = context.packetListener();
                    var connection = ((ServerCommonPacketListenerAccessor) handler).nekojs$connection();
                    var bundle = PackCacheExchange.respond(connection, reply);
                    if (bundle == null) return;
                    ServerConfigurationNetworking.send(handler, bundle);
                    handler.completeTask(PushTask.TYPE);
                }));
        ServerConfigurationConnectionEvents.DISCONNECT.register((handler, server) ->
                PackCacheExchange.cancel(((ServerCommonPacketListenerAccessor) handler).nekojs$connection()));
        ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            if (!PackSyncServer.enabled()) return;
            // Skip local in-memory connections, including the client hosting a LAN world.
            if (((ServerCommonPacketListenerAccessor) handler).nekojs$connection().isMemoryConnection()) return;
            if (!ServerConfigurationNetworking.canSend(handler, PackHashListPayload.TYPE)) return;
            handler.addTask(new PushTask(handler));
        });
    }

    /// Sends the hash list first, followed by a bundle when the sync mode and pack count require it.
    private record PushTask(ServerConfigurationPacketListenerImpl handler) implements ConfigurationTask {

        static final ConfigurationTask.Type TYPE = new ConfigurationTask.Type(PackSyncServer.TASK_ID);

        @Override
        public void start(Consumer<Packet<?>> sender) {
            try {
                List<SyncedPack> packs = PackSyncServer.collectSyncPacks();
                PackHashListPayload hashes = PackHashListPayload.of(packs);
                ServerConfigurationNetworking.send(handler, hashes);
                if (PackSyncServer.shouldSendBundle(packs.size())) {
                    if (packs.size() <= Long.SIZE && ServerConfigurationNetworking.canSend(handler, PackCacheExchange.Query.TYPE)) {
                        var connection = ((ServerCommonPacketListenerAccessor) handler).nekojs$connection();
                        PackCacheExchange.begin(connection, packs, query -> ServerConfigurationNetworking.send(handler, query));
                        return;
                    }
                    ServerConfigurationNetworking.send(handler, PackBundlePayload.of(packs));
                }
                LOGGER.info("Pushed {} script pack(s) to a configuring client", hashes.entries().size());
            } catch (Exception e) {
                LOGGER.error("[NEKO-3017] Script pack synchronization failed during configuration", e);
                handler.disconnect(Component.literal("[NEKO-3017] NekoJS script pack synchronization failed"));
                return;
            }
            handler.completeTask(TYPE);
        }

        @Override
        public ConfigurationTask.Type type() {
            return TYPE;
        }
    }

    /** Client side: configuration-phase receivers, unload on disconnect, and the CLIENT reload hook
     * (called from client init). */
    public static void registerClient(Runnable refreshPackResources) {
        ClientConfigurationNetworking.registerGlobalReceiver(PackHashListPayload.TYPE,
                (payload, context) -> handleHashList(payload, context, refreshPackResources));
        ClientConfigurationNetworking.registerGlobalReceiver(PackBundlePayload.TYPE,
                (payload, context) -> handleBundle(payload, context, refreshPackResources));
        ClientConfigurationNetworking.registerGlobalReceiver(PackCacheExchange.Query.TYPE, (query, context) ->
                context.client().execute(() -> context.responseSender().sendPacket(query.answer())));
        PackSyncClient.installClientReloadHook(() -> {
            boolean accepted = reloadClientScripts();
            if (accepted) refreshPackResources.run();
            return accepted;
        });
        // Both phases must unload the remote packs: an untrusted pack or a failed signature kicks the
        // client during the configuration phase, so it never reaches the play-phase disconnect
        ClientConfigurationConnectionEvents.DISCONNECT.register((handler, client) -> {
            boolean hadPacks = !ScriptPackRegistry.get().serverCachePacks().isEmpty();
            PackSyncClient.handleDisconnect(NekoJSFabricMod.runtimeRootOrNull());
            if (hadPacks) refreshPackResources.run();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            boolean hadPacks = !ScriptPackRegistry.get().serverCachePacks().isEmpty();
            PackSyncClient.handleDisconnect(NekoJSFabricMod.runtimeRootOrNull());
            if (hadPacks) refreshPackResources.run();
        });
    }

    /* ================= Client receivers (netty thread) ================= */

    private static void handleHashList(PackHashListPayload payload, ClientConfigurationNetworking.Context context,
                                       Runnable refreshPackResources) {
        Connection connection = context.packetContext().get(PacketContext.CONNECTION);
        if (connection == null || connection.isMemoryConnection()) return;
        String address = PackSyncClient.normalizeRemoteAddress(connection.getRemoteAddress());
        List<PackSyncClient.HashEntry> entries = payload.toClientEntries();
        PackSyncClient.prepareMainThreadWork();
        context.client().execute(() -> {
            try {
                PackSyncClient.Outcome outcome = PackSyncClient.handleHashList(
                        NekoJSFabricMod.runtimeRootOrNull(), address, entries);
                if (outcome.shouldDisconnect()) {
                    // Fatal rollback can already have cleared the registry before disconnect cleanup.
                    refreshPackResources.run();
                    var reason = new DisconnectionDetails(Component.literal(outcome.disconnect()));
                    context.client().schedule(() -> connection.disconnect(reason));
                }
            } finally {
                PackSyncClient.completeMainThreadWork();
            }
        });
        PackSyncClient.awaitMainThreadWork();
    }

    private static void handleBundle(PackBundlePayload payload, ClientConfigurationNetworking.Context context,
                                     Runnable refreshPackResources) {
        Connection connection = context.packetContext().get(PacketContext.CONNECTION);
        if (connection == null || connection.isMemoryConnection()) return;
        List<SyncedPack> packs = payload.toSyncedPacks();
        PackSyncClient.prepareMainThreadWork();
        context.client().execute(() -> {
            try {
                PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(
                        NekoJSFabricMod.runtimeRootOrNull(), packs);
                if (outcome.shouldDisconnect()) {
                    // The registry can be empty even while old remote resources remain mounted.
                    refreshPackResources.run();
                    var reason = new DisconnectionDetails(Component.literal(outcome.disconnect()));
                    context.client().schedule(() -> connection.disconnect(reason));
                }
            } finally {
                PackSyncClient.completeMainThreadWork();
            }
        });
        PackSyncClient.awaitMainThreadWork();
    }

    private static boolean reloadClientScripts() {
        // A production bundle must not be accepted unless the CLIENT reload owner is wired.
        NekoRuntimeRoot root = NekoJSFabricMod.runtimeRootOrNull();
        if (root == null) {
            LOGGER.error("Cannot reload CLIENT scripts after server pack sync: runtime root is unavailable");
            return false;
        }
        // The CLIENT manager may not exist yet (before autoLoadTypes, or in a dedicated server process),
        // and reload would throw
        if (root.scriptManagerOrNull(ScriptType.CLIENT) == null) {
            LOGGER.error("Cannot reload CLIENT scripts after server pack sync: CLIENT manager is unavailable");
            return false;
        }
        try {
            return root.reload(ScriptType.CLIENT).success();
        } catch (Exception failure) {
            LOGGER.error("CLIENT script reload after server pack sync failed", failure);
            return false;
        }
    }
}
