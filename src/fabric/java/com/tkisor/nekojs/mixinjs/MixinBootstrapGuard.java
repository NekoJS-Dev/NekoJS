package com.tkisor.nekojs.mixinjs;

import net.fabricmc.loader.api.FabricLoader;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import java.io.IOException;

/** Fabric metadata gate available before normal mod initialization. */
public final class MixinBootstrapGuard {
    private static final boolean ENABLED = SandboxConfigLoader
            .readMixinJsEnabled(FabricLoader.getInstance().getGameDir());

    private MixinBootstrapGuard() {}

    /** Startup snapshot shared by transformation guards and normal runtime admission. */
    public static boolean enabled() { return ENABLED; }

    public static boolean active(String loader, String minecraft, String version, String side, String hash, boolean managed) {
        if (!enabled()) return false;
        var fabric = FabricLoader.getInstance();
        if (managed) {
            try {
                if (!hash.equals(MixinLibrarySelection.selected(fabric.getGameDir()))) {
                    return false;
                }
            } catch (IOException invalidSelection) {
                return false; // Workspace preparation reports invalid selection data before root creation.
            }
        }
        return loader.equals("fabric") && fabric.isDevelopmentEnvironment() && fabric.isModLoaded("nekojs")
                && fabric.getEnvironmentType().name().equalsIgnoreCase(side)
                && fabric.getModContainer("minecraft").map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals(minecraft)).orElse(false)
                && fabric.getModContainer("fabricloader").map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals(version)).orElse(false);
    }
}
