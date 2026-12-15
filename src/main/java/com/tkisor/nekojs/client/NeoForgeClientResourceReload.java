//? if neoforge {
package com.tkisor.nekojs.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.network.PackSyncClientConnections;
import com.tkisor.nekojs.resource.NekoJSPackLoader;
import net.minecraft.client.Minecraft;

import java.util.concurrent.atomic.AtomicBoolean;

final class NeoForgeClientResourceReload {
    private static final AtomicBoolean requested = new AtomicBoolean();
    private static boolean local;
    private static boolean refreshing;

    private NeoForgeClientResourceReload() {}

    static void install() {
        NekoJSPackLoader.setLocalWorldCheck(NeoForgeClientResourceReload::hasLocalPacks);
        PackSyncClientConnections.onResourceChange(() -> requested.set(true));
    }

    private static boolean hasLocalPacks() {
        var listener = Minecraft.getInstance().getConnection();
        return listener != null && listener.getConnection().isMemoryConnection()
                && !ScriptPackRegistry.get().worldPacks().isEmpty();
    }

    /// Defer native reloads until after configuration work has released its main-thread latch.
    /// Coalesce a second change during a reload, including disconnect while mounting assets.
    static void tick() {
        boolean connected = hasLocalPacks();
        if (connected != local) {
            local = connected;
            requested.set(true);
        }
        if (refreshing || !requested.getAndSet(false)) return;
        var client = Minecraft.getInstance();
        refreshing = true;
        try {
            client.reloadResourcePacks().whenComplete((ignored, failure) -> client.execute(() -> {
                refreshing = false;
                if (failure != null) NekoJS.LOGGER.error("[NEKO-6011] Client pack refresh failed", failure);
            }));
        } catch (RuntimeException failure) {
            refreshing = false;
            NekoJS.LOGGER.error("[NEKO-6011] Cannot start client pack refresh", failure);
        }
    }

    /// The first resource pass reuses scripts loaded for early key registration.
    /// Later passes, including F3+T, regenerate assets from the last committed scripts.
    static void apply(NekoRuntimeRoot root, boolean gameLoadFinished, Runnable generateAssets) {
        if (!refreshing && (gameLoadFinished || !hasEarlyScripts(root))) {
            try {
                root.reload(ScriptType.CLIENT);
            } catch (Exception failure) {
                NekoJS.LOGGER.error("CLIENT script reload failed", failure);
                root.errorTracker().recordCallbackError(ScriptType.CLIENT, "client_reload", failure);
            }
        }
        generateAssets.run();
    }

    private static boolean hasEarlyScripts(NekoRuntimeRoot root) {
        var scripts = root.packRuntimeView(ScriptType.CLIENT);
        return !scripts.activeFailed() && scripts.entries().stream()
                .anyMatch(entry -> entry.status() == PackScriptView.Status.EXECUTED);
    }
}
//?}
