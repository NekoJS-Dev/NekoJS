//? if neoforge {
package com.tkisor.nekojs.platform.compat;

import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/// NeoForge compatibility services shared by the client and dedicated server.
/// Keep signatures loadable on both sides. Client-only symbols belong in [McClientCompat].
public final class McPlatformCompat {

    private static final Impl IMPL = CompatServiceLoader.loadUnique(
            Impl.class,
            McPlatformCompat.class.getClassLoader(),
            "a per-version impl (META-INF/services)");

    private McPlatformCompat() {}

    public static Impl get() {
        return IMPL;
    }

    public interface Impl {
        /// Tests the physical distribution, not the current logical side.
        boolean isClientDist();

        /// Checks whether the player has game master permissions.
        boolean isGameMaster(Player player);

        /// Registers `NekoScriptPayload` in both directions.
        void registerScriptPayload(PayloadRegistrar registrar);
    }
}
//?}
