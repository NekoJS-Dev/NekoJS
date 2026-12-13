//? if neoforge {
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.sync.PackSyncClient;
import com.tkisor.nekojs.platform.Platform;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;

/// Client-only hooks for reloading CLIENT scripts when remote packs are mounted or
/// unmounted. Disconnect unloads the packs but retains cached files for reuse by hash.
public final class PackSyncClientConnections {

    /// Reloads are skipped until the client runtime is bound and its script manager is available.
    private static volatile NekoRuntimeRoot runtimeRoot;

    private PackSyncClientConnections() {}

    /** Called by {@code NekoJSMod} after the root is assembled. */
    public static void bind(NekoRuntimeRoot root) {
        runtimeRoot = root;
    }

    static NekoRuntimeRoot runtimeRootOrNull() {
        return runtimeRoot;
    }

    public static void install() {
        PackSyncClient.installClientReloadHook(PackSyncClientConnections::reloadClientScripts);
        NeoForge.EVENT_BUS.addListener(PackSyncClientConnections::onLoggingOut);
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
            return root.reload(ScriptType.CLIENT).success();
        } catch (Exception failure) {
            NekoJS.LOGGER.error("CLIENT script reload after server pack sync failed", failure);
            return false;
        }
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        PackSyncClient.handleDisconnect(runtimeRoot);
    }
}
//?}
