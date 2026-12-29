//? if fabric {
/*package com.tkisor.nekojs.platform;

import com.tkisor.nekojs.mixinjs.MixinBootstrapGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies Fabric-side MixinWorkspace startup preparation wiring and unselected managed-jar
/// filtering in [FabricPlatform#shouldAdmitMixinPlan(Optional, String)].
class FabricMixinWorkspaceTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldAdmitMixinPlanFiltersOnlyUnselectedManagedJars() throws Exception {
        String selectedHash = "a".repeat(64);
        String staleHash = "b".repeat(64);

        Path manualManifest = writeManifest("manual.mf", "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 5\n");
        Path selectedManifest = writeManifest("selected.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 5\nNekoJS-Mixin-Managed: " + selectedHash + "\n");
        Path staleManifest = writeManifest("stale.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 5\nNekoJS-Mixin-Managed: " + staleHash + "\n");

        assertTrue(FabricPlatform.shouldAdmitMixinPlan(Optional.empty(), selectedHash),
                "missing manifest must not block manual carrier admission");
        assertTrue(FabricPlatform.shouldAdmitMixinPlan(Optional.of(manualManifest), selectedHash),
                "unmanaged manual carrier must be admitted so MixinPreparation detects manual conflicts");
        assertTrue(FabricPlatform.shouldAdmitMixinPlan(Optional.of(selectedManifest), selectedHash),
                "selected managed auto-jar must be admitted");
        assertFalse(FabricPlatform.shouldAdmitMixinPlan(Optional.of(staleManifest), selectedHash),
                "stale unselected managed auto-jar must be skipped");
        assertFalse(FabricPlatform.shouldAdmitMixinPlan(Optional.of(selectedManifest), null),
                "managed auto-jar must be skipped when selection is cleared");
    }

    @Test
    void bootstrapGuardRejectsLegacyFormat2Through4Manifests() throws Exception {
        String hash = "c".repeat(64);
        String owner = "nekojs_mixins_" + hash.substring(0, 16);

        Path format5Managed = writeManifest("f5-managed.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 5\nNekoJS-Mixin-Owner: " + owner
                        + "\nNekoJS-Mixin-Managed: " + hash + "\n");
        Path format5Manual = writeManifest("f5-manual.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 5\nNekoJS-Mixin-Owner: " + owner + "\n");
        Path format2Managed = writeManifest("f2-managed.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 2\nNekoJS-Mixin-Owner: " + owner
                        + "\nNekoJS-Mixin-Managed: " + hash + "\n");
        Path format3Managed = writeManifest("f3-managed.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 3\nNekoJS-Mixin-Owner: " + owner
                        + "\nNekoJS-Mixin-Managed: " + hash + "\n");
        Path format4Managed = writeManifest("f4-managed.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 4\nNekoJS-Mixin-Owner: " + owner
                        + "\nNekoJS-Mixin-Managed: " + hash + "\n");

        assertTrue(MixinBootstrapGuard.hasExpectedFormat(Optional.of(format5Managed), hash, true),
                "current Format 5 managed manifest must be accepted");
        assertTrue(MixinBootstrapGuard.hasExpectedFormat(Optional.of(format5Manual), hash, false),
                "current Format 5 manual manifest must be accepted");
        assertFalse(MixinBootstrapGuard.hasExpectedFormat(Optional.of(format2Managed), hash, true),
                "legacy Format 2 manifest must remain inert during bootstrap");
        assertFalse(MixinBootstrapGuard.hasExpectedFormat(Optional.of(format3Managed), hash, true),
                "legacy Format 3 manifest must remain inert during bootstrap");
        assertFalse(MixinBootstrapGuard.hasExpectedFormat(Optional.of(format4Managed), hash, true),
                "legacy Format 4 manifest must remain inert during bootstrap");
        assertFalse(MixinBootstrapGuard.hasExpectedFormat(Optional.of(format5Manual), hash, true),
                "manual manifest without NekoJS-Mixin-Managed must not activate as managed");
        assertFalse(MixinBootstrapGuard.hasExpectedFormat(Optional.empty(), hash, true),
                "missing manifest must be rejected");
    }

    @Test
    void fabricEntrypointAndBootstrapGuardWireManagedAutoPreparation() throws Exception {
        Path root = repoRoot();
        String modSource = Files.readString(
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricMod.java"),
                StandardCharsets.UTF_8);
        int workspaceInit = modSource.indexOf("initializeWorkspace();");
        int discovery = modSource.indexOf("FabricPluginLoader.loadPlugins();");
        int assembly = modSource.indexOf("NekoRuntimeAssembly.assemble(");
        int mixinPrepare = modSource.indexOf("MixinWorkspace::prepare");
        int wiring = modSource.indexOf("this.scriptEventsRegistrar.bindRuntime(");
        assertTrue(workspaceInit > 0 && discovery > workspaceInit && assembly > discovery
                        && mixinPrepare > assembly && wiring > mixinPrepare,
                "Fabric must supply MixinJS preparation to assembly after plugin discovery and before event wiring");

        String guardSource = Files.readString(
                root.resolve("src/fabric/java/com/tkisor/nekojs/mixinjs/MixinBootstrapGuard.java"),
                StandardCharsets.UTF_8);
        assertTrue(guardSource.contains("MixinLibrarySelection.selected("),
                "Fabric MixinBootstrapGuard must validate managed auto-jars against MixinLibrarySelection");
        assertTrue(guardSource.contains("NekoJS-Mixin-Format"),
                "Fabric MixinBootstrapGuard must validate NekoJS-Mixin-Format against the current format");
    }

    private Path writeManifest(String name, String content) throws Exception {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts")) && Files.isDirectory(dir.resolve("src"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("Cannot locate repo root from " + Path.of("").toAbsolutePath());
    }
}
*///?}
