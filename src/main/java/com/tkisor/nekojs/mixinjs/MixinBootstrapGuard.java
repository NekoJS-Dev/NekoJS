//? if neoforge {
package com.tkisor.nekojs.mixinjs;

import net.neoforged.fml.loading.FMLLoader;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import java.io.IOException;
import net.neoforged.fml.loading.FMLPaths;

/** Early metadata-only gate; never touches Minecraft classes or the runtime root. */
public final class MixinBootstrapGuard {
    private static final boolean ENABLED = SandboxConfigLoader
            .readMixinJsEnabled(FMLPaths.GAMEDIR.get());

    private MixinBootstrapGuard() {}

    /** Startup snapshot shared by transformation guards and normal runtime admission. */
    public static boolean enabled() { return ENABLED; }

    public static boolean active(String loader, String minecraft, String version, String side, String hash, boolean managed) {
        if (!enabled()) return false;
        if (managed) {
            try {
                if (!hash.equals(MixinLibrarySelection.selected(FMLPaths.GAMEDIR.get()))) return false;
            } catch (IOException invalidSelection) {
                return false; // Workspace preparation reports invalid selection data before root creation.
            }
        }
        var fml = FMLLoader.getCurrent();
        if (!loader.equals("neoforge") || fml.isProduction()
                || fml.getDist().isClient() != side.equals("client")) return false;
        var mods = fml.getLoadingModList().getMods();
        return mods.stream().anyMatch(mod -> mod.getModId().equals("nekojs"))
                && mods.stream().anyMatch(mod -> mod.getModId().equals("minecraft") && mod.getVersion().toString().equals(minecraft))
                && mods.stream().anyMatch(mod -> mod.getModId().equals("neoforge") && mod.getVersion().toString().equals(version));
    }
}
//?}
