package com.tkisor.nekojs.core.pack.sync;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.core.pack.tool.PackToolMain;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Exercise the same client projection, trust policy and dependency selection used by both loaders.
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
        ScriptPackRegistry.get().deactivateWorldPacks();
        ScriptPackRegistry.get().refreshGlobalPacks();
    }

    @Test
    void collectGathersEnabledClientSyncPacksOnly() throws Exception {
        config("all", true);
        pack(packsRoot, "synced", "{\"id\": \"synced\", \"clientSync\": true}");
        write(packsRoot.resolve("synced"), "server_scripts/one.js", "one()");
        write(packsRoot.resolve("synced"), "client_scripts/node_modules/pkg/index.js", "void 0;");
        pack(packsRoot, "server", "{\"id\":\"server\"}");
        write(packsRoot.resolve("server"), "server_scripts/one.js", "one()");
        Files.delete(packsRoot.resolve("server/client_scripts/hud.js"));
        pack(packsRoot, "no_sync", "{\"id\": \"no_sync\", \"clientSync\": false}");
        pack(packsRoot, "disabled", "{\"id\": \"disabled\", \"enabled\": false}");
        ScriptPackRegistry.get().refreshGlobalPacks(packsRoot);

        List<SyncedPack> packs = PackSyncServer.collectSyncPacks();

        assertEquals(1, packs.size());
        SyncedPack pack = packs.get(0);
        assertEquals("packs:synced", pack.syncId());
        assertEquals("GLOBAL", pack.scopeName());
        assertEquals(
            List.of("client_scripts/hud.js"),
            pack.files().stream().map(PackContentFile::relativePath).toList());
        assertEquals(
            PackHasher.hash(pack.manifestJson().getBytes(StandardCharsets.UTF_8), pack.files()),
            pack.hash());
        assertTrue(pack.manifestJson().contains("\"synced\""));
    }

    @Test
    void collectGathersGlobalBeforeWorldPacks() throws Exception {
        config("all", true);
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
    void signedMixedPackDistributesOnlyPublicClientContent() throws Exception {
        config("all");
        pack(packsRoot, "wallet", """
                {"formatVersion":1,"id":"wallet","version":"1.0.0",
                 "entries":{"client":["hud.js"],"server":["bank.js"],"startup":["init.js"],"test":["assert.js"]},
                 "capabilities":{"server":{"provides":["bank"]},"client":{"provides":["hud"]}},
                 "config":{"private":"confidential"},"environment":{"mods":{"clientonly":"*"}}}
                """);
        Path root = packsRoot.resolve("wallet");
        for (String path : List.of("server_scripts/bank.js", "startup_scripts/init.js", "test_scripts/assert.js",
                "data/wallet/recipe/example.json")) write(root, path, "confidential");
        write(root, "assets/wallet/icon.png", "icon");

        var keys = PackSigner.generateKeyPair();
        Path secret = Files.write(worldRoot.resolve("signing.pk8"), keys.getPrivate().getEncoded());
        Path publicKey = Files.write(worldRoot.resolve("signing.der"), keys.getPublic().getEncoded());
        PackToolMain.main(new String[]{"sign-client", root.toString(), "GLOBAL", "author",
                secret.toString(), publicKey.toString()});
        ScriptPackRegistry.get().refreshGlobalPacks(packsRoot);
        var packs = PackSyncServer.collectSyncPacks();
        assertEquals(1, packs.size());
        var pack = packs.getFirst();
        assertEquals(List.of("assets/wallet/icon.png", "client_scripts/hud.js"),
                pack.files().stream().map(PackContentFile::relativePath).toList());
        var manifest = JsonParser.parseString(pack.manifestJson()).getAsJsonObject();
        assertEquals(Set.of("client"), manifest.getAsJsonObject("entries").keySet());
        assertEquals(Set.of("client"), manifest.getAsJsonObject("capabilities").keySet());
        assertFalse(manifest.has("config"));
        assertTrue(manifest.has("environment"));
        assertTrue(Files.readString(root.resolve("manifest.json")).contains("confidential"));
        assertTrue(PackSignatureVerifier.verify(pack.syncId(), pack.scopeName(), pack.manifestJson(),
                pack.files(), false, null).valid());
        String localHash = PackHasher.hashPackDir(root);
        write(root, "server_scripts/bank.js", "changed");
        assertNotEquals(localHash, PackHasher.hashPackDir(root));
        assertEquals(packs, PackSyncServer.collectSyncPacks());

        config("all", true);
        write(root, "client_scripts/hud.js", "changed");
        assertTrue(PackSyncServer.collectSyncPacks().isEmpty(), "stale signatures cannot fall back to unsigned");
    }

    @Test
    void unsignedPolicyAndExistingClientSignature() throws Exception {
        config("all");
        String json = "{\"id\":\"demo\",\"version\":\"1.0.0\"}";
        pack(packsRoot, "demo", json);
        var registry = ScriptPackRegistry.get();
        registry.refreshGlobalPacks(packsRoot);
        assertTrue(PackSyncServer.collectSyncPacks().isEmpty());
        Path root = packsRoot.resolve("demo");
        var manifest = JsonParser.parseString(json).getAsJsonObject();
        var keys = PackSigner.generateKeyPair();
        manifest.add("signature", PackSigner.sign("original", keys, "packs:demo", "GLOBAL", json,
                PackHasher.readContentFiles(root)));
        Files.writeString(root.resolve("manifest.json"), manifest.toString());
        registry.refreshGlobalPacks(packsRoot);
        assertEquals(1, PackSyncServer.collectSyncPacks().size());
        var mismatched = new java.security.KeyPair(keys.getPublic(), PackSigner.generateKeyPair().getPrivate());
        assertThrows(java.io.IOException.class,
                () -> PackSigner.signClient("bad", mismatched, ScriptPackScope.GLOBAL, root));
        assertEquals(manifest.toString(), Files.readString(root.resolve("manifest.json")));
        manifest.addProperty("clientSync", false);
        Files.writeString(root.resolve("manifest.json"), manifest.toString());
        assertTrue(PackSyncServer.collectSyncPacks().isEmpty());
    }

    @Test
    void distributionHonorsProviderIdentityAndTransitiveAvailability() throws Exception {
        config("all", true);
        var registry = ScriptPackRegistry.get();
        Path world = worldRoot.resolve(ScriptPackRegistry.WORLD_PACKS_DIR);
        String descriptor = """
                {"formatVersion":1,"id":"%s","version":"1.0.0","entries":{"client":["hud.js"]},%s}
                """;
        pack(packsRoot, "economy", descriptor.formatted("economy", "\"clientSync\":true"));
        pack(packsRoot, "broken", descriptor.formatted("broken", "\"dependencies\":{\"absent\":\"*\"}"));
        pack(world, "wallet", descriptor.formatted("wallet", "\"dependencies\":{\"economy\":\"*\"}"));
        pack(world, "shop", descriptor.formatted("shop", "\"dependencies\":{\"wallet\":\"*\"}"));
        registry.refreshGlobalPacks(packsRoot);
        for (String policy : List.of("\"enabled\":false", "\"clientSync\":false")) {
            pack(world, "economy", descriptor.formatted("economy", policy));
            registry.activateWorldPacks(worldRoot);
            assertEquals(List.of("packs:economy"),
                    PackSyncServer.collectSyncPacks().stream().map(SyncedPack::syncId).toList());
        }
        pack(world, "economy", descriptor.formatted("economy", "\"clientSync\":true"));
        registry.activateWorldPacks(worldRoot);
        assertEquals(List.of("packs:economy", "worldpacks:economy", "worldpacks:shop", "worldpacks:wallet"),
                PackSyncServer.collectSyncPacks().stream().map(SyncedPack::syncId).toList());
    }

    @Test
    void contentLimitIsCheckedBeforeAdvertisingHashesAndDoesNotRestrictHashOnly() throws Exception {
        config("all", true);
        for (int i = 0; i < 64; i++) {
            pack(packsRoot, "test" + i, "{\"id\":\"test" + i + "\",\"clientSync\":true}");
        }
        ScriptPackRegistry.get().refreshGlobalPacks(packsRoot);
        var selected = PackSyncServer.collectSyncPacks();
        assertEquals(64, selected.size());
        assertTrue(PackSyncServer.shouldSendBundle(selected.size()));

        pack(packsRoot, "extra", "{\"id\":\"extra\",\"clientSync\":true}");
        ScriptPackRegistry.get().refreshGlobalPacks(packsRoot);
        var failure = assertThrows(IllegalStateException.class, PackSyncServer::collectSyncPacks);
        assertTrue(failure.getMessage().contains("65 (maximum 64)"), failure.getMessage());
        assertFalse(PackSyncServer.shouldSendBundle(65));

        config("hashOnly", true);
        assertEquals(65, PackSyncServer.collectSyncPacks().size());
        assertFalse(PackSyncServer.shouldSendBundle(65));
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
        config(packSyncMode, false);
    }

    private static void config(String packSyncMode, boolean allowUnsigned) {
        ClassFilter.INSTANCE.updateConfig(new SandboxConfig(
            false, false, false, false, true, true, false, true, packSyncMode, allowUnsigned, false));
    }

    private static void pack(Path root, String name, String manifestJson) throws Exception {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("manifest.json"), manifestJson);
        write(dir, "client_scripts/hud.js", "hud()");
    }

    private static void write(Path packDir, String relative, String content) throws Exception {
        Path file = packDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
