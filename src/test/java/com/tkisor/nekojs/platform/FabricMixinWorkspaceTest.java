//? if fabric {
/*package com.tkisor.nekojs.platform;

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

        Path manualManifest = writeManifest("manual.mf", "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 2\n");
        Path selectedManifest = writeManifest("selected.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 2\nNekoJS-Mixin-Managed: " + selectedHash + "\n");
        Path staleManifest = writeManifest("stale.mf",
                "Manifest-Version: 1.0\nNekoJS-Mixin-Format: 2\nNekoJS-Mixin-Managed: " + staleHash + "\n");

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
    void fabricEntrypointAndBootstrapGuardWireManagedAutoPreparation() throws Exception {
        Path root = repoRoot();
        String modSource = Files.readString(
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricMod.java"),
                StandardCharsets.UTF_8);
        int workspaceInit = modSource.indexOf("initializeWorkspace();");
        int mixinPrepare = modSource.indexOf("MixinWorkspace.prepare();");
        int scriptInit = modSource.indexOf("initializeScripts();");
        assertTrue(workspaceInit > 0 && mixinPrepare > workspaceInit && scriptInit > mixinPrepare,
                "NekoJSFabricMod must call MixinWorkspace.prepare() after initializeWorkspace() and before initializeScripts()");

        String guardSource = Files.readString(
                root.resolve("src/fabric/java/com/tkisor/nekojs/mixinjs/MixinBootstrapGuard.java"),
                StandardCharsets.UTF_8);
        assertTrue(guardSource.contains("MixinLibrarySelection.selected("),
                "Fabric MixinBootstrapGuard must validate managed auto-jars against MixinLibrarySelection");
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
