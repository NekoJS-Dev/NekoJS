package com.tkisor.nekojs.core.pack.sync;

import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Server gather tests: only GLOBAL/WORLD packs that are enabled and have clientSync set are
 * collected, the syncId, hash and raw manifest are built correctly, and the engine.toml
 * switches are read.
 */
class PackSyncServerTest {

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @TempDir
    Path packsRoot;

    @TempDir
    Path worldRoot;

    @AfterEach
    void cleanup() {
        ClassFilter.INSTANCE.updateConfig(SandboxConfig.defaultConfig());
        ScriptPackRegistry.get().deactivateServerCachePacks();
    }

    @Test
    void collectGathersEnabledClientSyncPacksOnly() throws Exception {
        pack(packsRoot, "synced", "{\"id\": \"synced\", \"clientSync\": true}");
        write(packsRoot.resolve("synced"), "server_scripts/one.js", "one()");
        pack(packsRoot, "no_sync", "{\"id\": \"no_sync\", \"clientSync\": false}");
        pack(packsRoot, "disabled", "{\"id\": \"disabled\", \"enabled\": false}");
        ScriptPackRegistry.get().refreshGlobalPacks(packsRoot);

        List<SyncedPack> packs = PackSyncServer.collectSyncPacks();

        assertEquals(1, packs.size());
        SyncedPack pack = packs.get(0);
        assertEquals("packs:synced", pack.syncId());
        assertEquals("GLOBAL", pack.scopeName());
        assertEquals(
            List.of("server_scripts/one.js"),
            pack.files().stream().map(PackContentFile::relativePath).toList());
        assertEquals(
            PackHasher.hash(pack.manifestJson().getBytes(StandardCharsets.UTF_8), pack.files()),
            pack.hash());
        assertTrue(pack.manifestJson().contains("\"synced\""));
    }

    @Test
    void collectGathersGlobalBeforeWorldPacks() throws Exception {
        pack(packsRoot, "zeta", "{\"id\": \"zeta\", \"clientSync\": true}");
        pack(packsRoot, "alpha", "{\"id\": \"alpha\", \"clientSync\": true}");
        ScriptPackRegistry.get().refreshGlobalPacks(packsRoot);
        Path worldPacks = worldRoot.resolve(ScriptPackRegistry.WORLD_PACKS_DIR);
        pack(worldPacks, "beta", "{\"id\": \"beta\", \"clientSync\": true}");
        pack(worldPacks, "nosync", "{\"id\": \"nosync\", \"clientSync\": false}");
        ScriptPackRegistry.get().activateWorldPacks(worldRoot);
        try {
            List<SyncedPack> packs = PackSyncServer.collectSyncPacks();

            // GLOBAL (alphabetical) → WORLD (alphabetical); the clientSync=false WORLD pack is not gathered
            assertEquals(List.of("packs:alpha", "packs:zeta", "worldpacks:beta"),
                    packs.stream().map(SyncedPack::syncId).toList());
        } finally {
            ScriptPackRegistry.get().deactivateWorldPacks();
        }
    }

    @Test
    void enabledAndModeReadFromEngineConfig() {
        assertFalse(PackSyncServer.enabled()); // Off by default.
        config("hashOnly");
        assertTrue(PackSyncServer.enabled());
        assertTrue(PackSyncServer.hashOnly());
        config("all");
        assertTrue(PackSyncServer.enabled());
        assertFalse(PackSyncServer.hashOnly());
    }

    /** Config-phase push-order gate: the hash list always goes first; the bundle follows only when not hashOnly and packs exist. */
    @Test
    void bundleSendDecisionMatrix() {
        config("all");
        assertTrue(PackSyncServer.shouldSendBundle(1));
        assertFalse(PackSyncServer.shouldSendBundle(0));
        config("hashOnly");
        assertFalse(PackSyncServer.shouldSendBundle(1));
        assertFalse(PackSyncServer.shouldSendBundle(0));
    }

    private static void config(String packSyncMode) {
        ClassFilter.INSTANCE.updateConfig(new SandboxConfig(
            false, false, false, false, true, true, false, true, packSyncMode, false, false));
    }

    private static void pack(Path root, String name, String manifestJson) throws Exception {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("manifest.json"), manifestJson);
    }

    private static void write(Path packDir, String relative, String content) throws Exception {
        Path file = packDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
