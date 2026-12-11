//? if neoforge {
package com.tkisor.nekojs.mixinjs;

import net.neoforged.fml.loading.FMLLoader;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import java.io.IOException;
import java.util.jar.Manifest;
import net.neoforged.fml.loading.FMLPaths;

/** Early metadata-only gate; never touches Minecraft classes or the runtime root. */
public final class MixinBootstrapGuard {
    private static final String EXPECTED_FORMAT = "5";
    private static final boolean ENABLED = SandboxConfigLoader
            .readMixinJsEnabled(FMLPaths.GAMEDIR.get());

    private MixinBootstrapGuard() {}

    /** Startup snapshot shared by transformation guards and normal runtime admission. */
    public static boolean enabled() { return ENABLED; }

    public static boolean active(String loader, String minecraft, String version, String side, String hash, boolean managed) {
        if (!enabled() || hash == null || !hash.matches("[0-9a-f]{64}")) return false;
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
        var loading = fml.getLoadingModList();
        var mods = loading.getMods();
        if (!(mods.stream().anyMatch(mod -> mod.getModId().equals("nekojs"))
                && mods.stream().anyMatch(mod -> mod.getModId().equals("minecraft") && mod.getVersion().toString().equals(minecraft))
                && mods.stream().anyMatch(mod -> mod.getModId().equals("neoforge") && mod.getVersion().toString().equals(version)))) {
            return false;
        }
        for (var library : loading.getGameLibraries()) {
            if (matchesFormat(library.getContents().getManifest(), hash, managed)) return true;
        }
        if (!managed) {
            String expectedOwner = "nekojs_mixins_" + hash.substring(0, 16);
            for (var mod : mods) {
                if (expectedOwner.equals(mod.getModId())
                        && matchesFormat(mod.getOwningFile().getFile().getContents().getManifest(), hash, false)) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean matchesFormat(Manifest manifest, String hash, boolean managed) {
        if (manifest == null || hash == null || !hash.matches("[0-9a-f]{64}")) return false;
        var attrs = manifest.getMainAttributes();
        if (!EXPECTED_FORMAT.equals(attrs.getValue("NekoJS-Mixin-Format"))) return false;
        String expectedOwner = "nekojs_mixins_" + hash.substring(0, 16);
        if (!expectedOwner.equals(attrs.getValue("NekoJS-Mixin-Owner"))) return false;
        String managedAttr = attrs.getValue("NekoJS-Mixin-Managed");
        return managed ? hash.equals(managedAttr) : managedAttr == null;
    }
}
//?}
