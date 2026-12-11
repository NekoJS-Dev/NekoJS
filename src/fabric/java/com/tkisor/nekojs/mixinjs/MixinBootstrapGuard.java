package com.tkisor.nekojs.mixinjs;

import net.fabricmc.loader.api.FabricLoader;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.jar.Manifest;

/** Fabric metadata gate available before normal mod initialization. */
public final class MixinBootstrapGuard {
    private static final String EXPECTED_FORMAT = "5";

    private static final class EnabledHolder {
        static final boolean VALUE = SandboxConfigLoader
                .readMixinJsEnabled(FabricLoader.getInstance().getGameDir());
    }

    private MixinBootstrapGuard() {}

    /** Startup snapshot shared by transformation guards and normal runtime admission. */
    public static boolean enabled() { return EnabledHolder.VALUE; }

    public static boolean active(String loader, String minecraft, String version, String side, String hash, boolean managed) {
        if (!enabled() || hash == null || !hash.matches("[0-9a-f]{64}")) return false;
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
        if (!(loader.equals("fabric") && fabric.isDevelopmentEnvironment() && fabric.isModLoaded("nekojs")
                && fabric.getEnvironmentType().name().equalsIgnoreCase(side)
                && fabric.getModContainer("minecraft").map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals(minecraft)).orElse(false)
                && fabric.getModContainer("fabricloader").map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals(version)).orElse(false))) {
            return false;
        }
        String expectedOwner = "nekojs_mixins_" + hash.substring(0, 16);
        return fabric.getModContainer(expectedOwner)
                .map(mod -> hasExpectedFormat(mod.findPath("META-INF/MANIFEST.MF"), hash, managed))
                .orElse(false);
    }

    /** Verifies that a carrier manifest matches the current format and owner/managed identity. */
    public static boolean hasExpectedFormat(Optional<Path> manifestPath, String hash, boolean managed) {
        if (manifestPath.isEmpty() || hash == null || !hash.matches("[0-9a-f]{64}")) return false;
        try (var input = Files.newInputStream(manifestPath.get())) {
            var attrs = new Manifest(input).getMainAttributes();
            if (!EXPECTED_FORMAT.equals(attrs.getValue("NekoJS-Mixin-Format"))) return false;
            String expectedOwner = "nekojs_mixins_" + hash.substring(0, 16);
            if (!expectedOwner.equals(attrs.getValue("NekoJS-Mixin-Owner"))) return false;
            String managedAttr = attrs.getValue("NekoJS-Mixin-Managed");
            return managed ? hash.equals(managedAttr) : managedAttr == null;
        } catch (IOException failure) {
            return false;
        }
    }
}
