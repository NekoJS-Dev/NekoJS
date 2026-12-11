package com.tkisor.nekojs.mixinjs;

import net.neoforged.fml.loading.FMLLoader;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Manifest;
import net.neoforged.fml.loading.FMLPaths;

/** Early metadata-only gate for the legacy loader. */
public final class MixinBootstrapGuard {
    private static final String EXPECTED_FORMAT = "5";
    private static final boolean ENABLED = SandboxConfigLoader
            .readMixinJsEnabled(FMLPaths.GAMEDIR.get());

    private MixinBootstrapGuard() {}

    /** Startup snapshot shared by transformation guards and normal runtime admission. */
    public static boolean enabled() { return ENABLED; }

    public static boolean active(String loader, String minecraft, String version, String side, String hash, boolean managed) {
        if (!enabled() || managed || hash == null || !hash.matches("[0-9a-f]{64}")) return false;
        if (!loader.equals("neoforge") || FMLLoader.isProduction()
                || FMLLoader.getDist().isClient() != side.equals("client")) return false;
        var mods = FMLLoader.getLoadingModList().getMods();
        if (!(mods.stream().anyMatch(mod -> mod.getModId().equals("nekojs"))
                && mods.stream().anyMatch(mod -> mod.getModId().equals("minecraft") && mod.getVersion().toString().equals(minecraft))
                && mods.stream().anyMatch(mod -> mod.getModId().equals("neoforge") && mod.getVersion().toString().equals(version)))) {
            return false;
        }
        String expectedOwner = "nekojs_mixins_" + hash.substring(0, 16);
        for (var mod : mods) {
            if (!expectedOwner.equals(mod.getModId())) continue;
            Path manifestPath = mod.getOwningFile().getFile().findResource("META-INF", "MANIFEST.MF");
            if (!Files.isRegularFile(manifestPath)) return false;
            try (var input = Files.newInputStream(manifestPath)) {
                var attrs = new Manifest(input).getMainAttributes();
                return EXPECTED_FORMAT.equals(attrs.getValue("NekoJS-Mixin-Format"))
                        && expectedOwner.equals(attrs.getValue("NekoJS-Mixin-Owner"))
                        && attrs.getValue("NekoJS-Mixin-Managed") == null;
            } catch (IOException failure) {
                return false;
            }
        }
        return false;
    }
}
