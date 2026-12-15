//? if neoforge {
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.core.pack.sync.PackSyncClient;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;
import com.tkisor.nekojs.core.pack.sync.SyncedPack;

/// Configuration-phase pack sync must finish before vanilla validates the registry.
/// Use the connection's remote address for trust checks because the play-phase
/// listener is not available yet.
public final class PackSyncMessageHandler {

    private PackSyncMessageHandler() {}

    public static void handleCacheQuery(PackCacheExchange.Query query, IPayloadContext context) {
        if (context.connection().isMemoryConnection()) return;
        context.enqueueWork(() -> context.reply(query.answer()));
    }

    public static void handleCacheReply(PackCacheExchange.Reply reply, IPayloadContext context) {
        context.enqueueWork(() -> {
            var bundle = PackCacheExchange.respond(context.connection(), reply);
            if (bundle == null) return;
            context.reply(bundle);
            context.finishCurrentTask(PackSyncConfigurationTask.TYPE);
        });
    }

    /**
     * S2C configuration-phase hash list. Local/singleplayer memory connections are skipped, because the
     * sync semantics only apply to real remote connections.
     */
    public static void handleHashListOnClient(PackHashListPayload payload, IPayloadContext context) {
        if (context.connection().isMemoryConnection()) return;
        String address = PackSyncClient.normalizeRemoteAddress(context.connection().getRemoteAddress());
        List<PackSyncClient.HashEntry> entries = payload.toClientEntries();
        PackSyncClient.prepareMainThreadWork();
        context.enqueueWork(() -> {
            try {
                PackSyncClientConnections.track(context.connection());
                PackSyncClient.Outcome outcome = PackSyncClient.handleHashList(
                        PackSyncClientConnections.runtimeRootOrNull(), address, entries);
                if (outcome.shouldDisconnect()) {
                    context.disconnect(Component.literal(outcome.disconnect()));
                }
            } finally {
                PackSyncClient.completeMainThreadWork();
            }
        });
        PackSyncClient.awaitMainThreadWork();
    }

    /**
     * S2C configuration-phase bundle. When the pipeline rejects it (signature failure, integrity failure
     * or untrusted server), it disconnects and shows the reason.
     */
    public static void handleBundleOnClient(PackBundlePayload payload, IPayloadContext context) {
        if (context.connection().isMemoryConnection()) return;
        List<SyncedPack> packs = payload.toSyncedPacks();
        PackSyncClient.prepareMainThreadWork();
        context.enqueueWork(() -> {
            try {
                PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(
                        PackSyncClientConnections.runtimeRootOrNull(), packs);
                if (outcome.shouldDisconnect()) {
                    context.disconnect(Component.literal(outcome.disconnect()));
                }
            } finally {
                PackSyncClient.completeMainThreadWork();
            }
        });
        PackSyncClient.awaitMainThreadWork();
    }
}
//?}
