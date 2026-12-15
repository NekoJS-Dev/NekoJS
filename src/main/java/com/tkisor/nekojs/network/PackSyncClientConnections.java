//? if neoforge {
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.sync.PackSyncClient;
import net.minecraft.network.Connection;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import com.tkisor.nekojs.platform.Platform;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;

/// Client-only hooks for reloading CLIENT scripts when remote packs are mounted or
/// unmounted. Disconnect unloads the packs but retains cached files for reuse by hash.
public final class PackSyncClientConnections {

    /// Reloads are skipped until the client runtime is bound and its script manager is available.
    private static volatile NekoRuntimeRoot runtimeRoot;

    private static Connection trackedConnection;
    private static volatile Runnable requestResources = () -> {};

    private PackSyncClientConnections() {}

    /** Called by {@code NekoJSMod} after the root is assembled. */
    public static void bind(NekoRuntimeRoot root) {
        runtimeRoot = root;
    }

    static NekoRuntimeRoot runtimeRootOrNull() {
        return runtimeRoot;
    }

    public static void onResourceChange(Runnable request) {
        requestResources = request;
    }

    /// Configuration can fail before LoggingOut ever fires. Watch only the connection
    /// which owns the current server cache, on the same thread used for activation.
    static void track(Connection connection) {
        if (trackedConnection != null && trackedConnection != connection) disconnect();
        trackedConnection = connection;
    }

    public static void install() {
        PackSyncClient.installClientReloadHook(PackSyncClientConnections::reloadClientScripts);
        NeoForge.EVENT_BUS.addListener(PackSyncClientConnections::onLoggingOut);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if (trackedConnection != null && !trackedConnection.isConnected()) disconnect();
        });
    }

    private static boolean reloadClientScripts() {
        NekoRuntimeRoot root = runtimeRoot;
        if (!Platform.isClient() || root == null) {
            NekoJS.LOGGER.error("Cannot reload CLIENT scripts after server pack sync: client runtime is unavailable");
            return false;
        }
        var manager = root.scriptManagerOrNull(ScriptType.CLIENT);
        if (manager == null) {
            NekoJS.LOGGER.error("Cannot reload CLIENT scripts after server pack sync: CLIENT manager is unavailable");
            return false;
        }
        NekoJS.LOGGER.debug("Reloading CLIENT scripts after server pack sync change");
        try {
            boolean accepted = root.reload(ScriptType.CLIENT).success();
            if (accepted) requestResources.run();
            return accepted;
        } catch (Exception failure) {
            NekoJS.LOGGER.error("CLIENT script reload after server pack sync failed", failure);
            return false;
        }
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (trackedConnection != null && (event.getConnection() == trackedConnection
                || !trackedConnection.isConnected())) disconnect();
    }

    private static void disconnect() {
        trackedConnection = null;
        boolean hadPacks = !ScriptPackRegistry.get().serverCachePacks().isEmpty();
        var outcome = PackSyncClient.handleDisconnect(runtimeRoot);
        if (hadPacks) requestResources.run();
        if (outcome.shouldDisconnect()) NekoJS.LOGGER.warn("Script pack cleanup: {}", outcome.disconnect());
    }
}
//?}
