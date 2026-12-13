//? if neoforge {
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.pack.sync.PackSyncServer;
import com.tkisor.nekojs.core.pack.sync.SyncedPack;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.server.network.ConfigurationTask;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
/// Sends pack hashes during NeoForge connection configuration. Unless the mode is
/// `hashOnly`, a nonempty bundle follows immediately so the client has the packs
/// before registry checks.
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
                listener.send(PackBundlePayload.of(packs));
            }
        } catch (Exception e) {
            NekoJS.LOGGER.error("Failed to push script pack sync during configuration", e);
        } finally {
            listener.finishCurrentTask(type());
        }
    }

    @Override
    public ConfigurationTask.Type type() {
        return TYPE;
    }
}
//?}
