//? if neoforge {
package com.tkisor.nekojs.client;

import net.minecraft.client.Minecraft;
import com.tkisor.nekojs.platform.compat.McPlatformCompat;

/// Dispatches `CLIENT` reloads to the client thread, including requests from an
/// integrated server. Check [#isClientDist()] before calling [#execute] so dedicated
/// servers never access client classes.
public final class ClientReloadExecutor {

    private ClientReloadExecutor() {}

    public static boolean isClientDist() {
        return McPlatformCompat.get().isClientDist();
    }

    /**
     * Runs the task on the client main thread. The command side returns immediately; the reload
     * flow reports the result through its own broadcast and logs.
     */
    public static void execute(Runnable task) {
        Minecraft.getInstance().execute(task);
    }
}
//?}
