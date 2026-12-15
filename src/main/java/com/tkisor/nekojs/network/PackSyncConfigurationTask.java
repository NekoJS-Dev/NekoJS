//? if neoforge {
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.pack.sync.PackSyncServer;
import com.tkisor.nekojs.core.pack.sync.SyncedPack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.server.network.ConfigurationTask;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;

import java.util.List;
import java.util.function.Consumer;

/// Sends hashes before the optional cache negotiation and waits for the missing-pack
/// request before completing configuration. Legacy peers receive the full bundle.
public class PackSyncConfigurationTask implements ConfigurationTask {

    public static final ConfigurationTask.Type TYPE = new ConfigurationTask.Type(PackSyncServer.TASK_ID);

    private final ServerConfigurationPacketListener listener;

    private PackSyncConfigurationTask(ServerConfigurationPacketListener listener) {
        this.listener = listener;
    }

    /// Skips local connections and servers with pack sync disabled.
    public static void register(RegisterConfigurationTasksEvent event) {
        if (!PackSyncServer.enabled()) return;
        ServerConfigurationPacketListener listener = event.getListener();
        if (listener.getConnection().isMemoryConnection()) return;
        event.register(new PackSyncConfigurationTask(listener));
    }

    @Override
    public void start(Consumer<Packet<?>> sender) {
        try {
            List<SyncedPack> packs = PackSyncServer.collectSyncPacks();
            PackHashListPayload hashes = PackHashListPayload.of(packs);
            listener.send(hashes);
            if (PackSyncServer.shouldSendBundle(packs.size())) {
                if (packs.size() <= Long.SIZE && listener.hasChannel(PackCacheExchange.Query.TYPE)
                        && listener.hasChannel(PackCacheExchange.Reply.TYPE)) {
                    var connection = listener.getConnection();
                    PackCacheExchange.begin(connection, packs, listener::send);
                    connection.channel().closeFuture().addListener(ignored -> PackCacheExchange.cancel(connection));
                    return;
                }
                listener.send(PackBundlePayload.of(packs));
            }
        } catch (Exception e) {
            NekoJS.LOGGER.error("[NEKO-3017] Script pack synchronization failed during configuration", e);
            listener.disconnect(Component.literal("[NEKO-3017] NekoJS script pack synchronization failed"));
            return;
        }
        listener.finishCurrentTask(type());
    }

    @Override
    public ConfigurationTask.Type type() {
        return TYPE;
    }
}
//?}
