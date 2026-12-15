//? if neoforge {
package com.tkisor.nekojs.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.PackScriptView;

final class NeoForgeClientResourceReload {
    private NeoForgeClientResourceReload() {}

    /// The first resource pass reuses scripts loaded for early key registration.
    /// Later passes, including F3+T, regenerate assets from the last committed scripts.
    static void apply(NekoRuntimeRoot root, boolean gameLoadFinished, Runnable generateAssets) {
        if (gameLoadFinished || !hasEarlyScripts(root)) {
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
