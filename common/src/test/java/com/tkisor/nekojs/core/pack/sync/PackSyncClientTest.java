package com.tkisor.nekojs.core.pack.sync;

import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.NekoSharedEngine;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.module.NekoModuleError;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoTrustApprovedSource;
import com.tkisor.nekojs.core.module.NekoRuntimeTrustContext;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.script.ScriptOwner;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.security.KeyPair;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import graal.graalvm.polyglot.Engine;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Assertions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end client sync tests: signature, write to disk, rescan and compare hashes, trust, then
 * activation and reload, plus the disconnect behavior of each rejection branch (unsigned,
 * untrusted, hash mismatch) and the hashOnly client mode.
 */
class PackSyncClientTest {

    @BeforeAll
    static void initPlatform() throws Exception {
        TestPlatformInit.ensureInitialized();
        // Signing key pins survive JVM restarts, but this run generates new keys.
        Files.deleteIfExists(
            NekoJSPaths.get().config().resolve(PackSyncTrustStore.FILE_NAME));
    }

    private final AtomicInteger reloads = new AtomicInteger();
    private NekoRuntimeTrustContext runtimeTrust;
    private NekoRuntimeRoot runtimeRoot;
    private Engine runtimeEngine;

    @BeforeEach
    void installTestRuntimeBinding() {
        runtimeTrust = NekoRuntimeTrustContext.local();
        runtimeEngine = Engine.newBuilder().build();
        runtimeRoot = runtimeRoot(runtimeTrust, runtimeEngine);
    }

    @AfterEach
    void cleanup() {
        ClassFilter.INSTANCE.updateConfig(SandboxConfig.defaultConfig());
        PackSyncClient.installClientReloadHook(() -> true);
        PackSyncClient.handleDisconnect(runtimeRoot);
        PackSyncClient.installClientReloadHook(null);
        runtimeRoot.closeSilently();
        runtimeEngine.close();
    }

    @Test
    void nonClientContentIsRejectedBeforeStaging() {
        config("all", true);
        for (String path : List.of("server_scripts/server.js", "test_scripts/test.js", "startup_scripts/init.js",
                "data/demo/recipe/x.json", "client_scripts/../server_scripts/server.js")) {
            var pack = pack("packs:demo", "GLOBAL", "{\"id\":\"demo\"}", path, "void 0;");
            PackSyncClient.handleHashList(runtimeRoot, "srv-projection.test", hashes(pack));
            var outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));
            assertTrue(outcome.shouldDisconnect());
            assertTrue(outcome.disconnect().contains("non-client or invalid path"), outcome.disconnect());
        }
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
    }

    @Test
    void unsignedPackRejectedByDefault() {
        config("all", false);
        String manifest = "{\"id\": \"demo\", \"version\": \"1.0.0\"}";
        SyncedPack pack = pack("packs:demo", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-unsigned.test", hashes(pack));

        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertTrue(outcome.shouldDisconnect());
        assertTrue(outcome.disconnect().contains("unsigned"));
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        assertEquals(0, reloads.get());
    }

    @Test
    void explicitUnsignedPolicyStillRequiresServerTrustAndNeverCreatesSigningEvidence() {
        config("all", true);
        installCountingReloadHook();
        String address = "srv-unsigned-approved.test";
        SyncedPack pack = pack("packs:unsigned", "GLOBAL", "{\"id\":\"unsigned\",\"version\":\"1.0.0\"}",
                "client_scripts/main.js", "module.exports=1;");
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(pack));
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).shouldDisconnect());
        PackSyncTrustStore.get().trustServer(address);
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(pack));
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());
        Path file = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(address))
                .resolve(SyncedPack.encodeSyncId(pack.syncId())).resolve("client_scripts/main.js");
        assertEquals(NekoTrustApprovedSource.Kind.REMOTE_UNSIGNED_AUTHORIZED, runtimeTrust.approvalFor(file).kind());
        assertNull(runtimeTrust.approvalFor(file).keyId());
        PackSyncClient.handleDisconnect(runtimeRoot);
        assertNull(runtimeTrust.approvalFor(file), "revoked remote files must never fall back to local trust");
    }

    @Test
    void failedVersionedSameBucketCandidateKeepsItsHealthyActivationAndCredentials() {
        config("all", true);
        var type = ScriptType.CLIENT;
        runtimeRoot.createScriptManager(type);
        AtomicReference<Throwable> lastReloadFailure = new AtomicReference<>();
        PackSyncClient.installClientReloadHook(() -> {
            try { runtimeRoot.reload(type); return true; }
            catch (NekoReloadException failure) { lastReloadFailure.set(failure); return false; }
        });
        String manifest = "{\"formatVersion\":1,\"id\":\"replacement\",\"version\":\"1.0.0\",\"entries\":{\"client\":[\"main.js\"]}}";
        SyncedPack oldPack = pack("packs:replacement", "GLOBAL", manifest, "client_scripts/main.js", "global.count=(global.count||0)+1;");
        SyncedPack badPack = pack("packs:replacement", "GLOBAL", manifest, "client_scripts/main.js", "throw Error('candidate rejected');");
        String address = "srv-versioned-replacement.test";
        PackSyncTrustStore.get().trustServer(address);
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(oldPack));
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(oldPack)).disconnect(), () -> "Reload failure: " + lastReloadFailure.get());
        var healthy = runtimeRoot.packActivations(type);
        assertEquals(1, healthy.size());
        assertEquals("SERVER_CACHE:packs:replacement", healthy.getFirst().selector());
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(badPack));
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of(badPack)).shouldDisconnect());
        assertEquals(healthy, runtimeRoot.packActivations(type));
        Path file = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(address))
                .resolve(SyncedPack.encodeSyncId(oldPack.syncId())).resolve("client_scripts/main.js");
        assertEquals(NekoTrustApprovedSource.Kind.REMOTE_UNSIGNED_AUTHORIZED, runtimeTrust.approvalFor(file).kind());
    }

    @Test
    void versionedRemoteDescriptorsAreValidatedBeforePhysicalReplacementOrReload() {
        config("all", true); installCountingReloadHook();
        String address = "srv-invalid-descriptor.test";
        PackSyncTrustStore.get().trustServer(address);
        for (String fields : List.of("\"entries\":{\"client\":[\"missing.js\"]}", "\"entries\":{},\"unknown\":true")) {
            SyncedPack invalid = pack("packs:invalid", "GLOBAL",
                    "{\"formatVersion\":1,\"id\":\"invalid\",\"version\":\"1.0.0\"," + fields + "}",
                    "client_scripts/main.js", "module.exports=1;");
            PackSyncClient.handleHashList(runtimeRoot, address, hashes(invalid));
            var outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(invalid));
            assertTrue(outcome.shouldDisconnect());
            assertTrue(outcome.disconnect().contains("NEKO-1016"), outcome.disconnect());
            assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        }
        assertEquals(0, reloads.get());
    }

    @Test
    void untrustedServerDisconnectsWithTrustHint() {
        config("all", false);
        String manifest = signed("packs:demo", "GLOBAL", "key-untrusted");
        SyncedPack pack = pack("packs:demo", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-untrusted.test", hashes(pack));

        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertTrue(outcome.shouldDisconnect());
        assertTrue(outcome.disconnect().contains("/nekojs trust srv-untrusted.test"));
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
    }

    @Test
    void trustedServerActivatesAndReloads() {
        config("all", false);
        installCountingReloadHook();
        String manifest = signed("packs:demo", "GLOBAL", "key-trusted");
        SyncedPack pack = pack("packs:demo", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-trusted.test", hashes(pack));
        PackSyncTrustStore.get().trustServer("srv-trusted.test");

        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertNull(outcome.disconnect());
        List<ScriptPack> active = ScriptPackRegistry.get().serverCachePacks();
        assertEquals(1, active.size());
        assertEquals("demo", active.get(0).id());
        assertTrue(active.get(0).enabled());
        assertEquals(1, reloads.get());

        // Accepting a signed pack from a trusted server pins its signing key.
        JsonObject signature = JsonParser.parseString(manifest).getAsJsonObject().getAsJsonObject("signature");
        String keyId = signature.get("keyId").getAsString();
        assertNotNull(PackSyncTrustStore.get().forServer("srv-trusted.test").trustedPublicKey(keyId));

        PackSyncClient.handleDisconnect(runtimeRoot);
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        assertEquals(2, reloads.get());
    }

    @Test
    void missingClientReloadHookRejectsAnOtherwiseTrustedBundle() {
        config("all", false);
        PackSyncClient.installClientReloadHook(null);
        String syncId = "packs:missing-reload-hook";
        String manifest = signed(syncId, "GLOBAL", "key-missing-reload-hook",
                "client_scripts/hud.js", "module.exports = 'hook-missing';\n");
        SyncedPack pack = pack(syncId, "GLOBAL", manifest,
                "client_scripts/hud.js", "module.exports = 'hook-missing';\n");
        PackSyncClient.handleHashList(runtimeRoot, "srv-missing-reload-hook.test", hashes(pack));
        PackSyncTrustStore.get().trustServer("srv-missing-reload-hook.test");

        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertTrue(outcome.shouldDisconnect(), "a missing production reload hook must reject the bundle");
        assertTrue(outcome.disconnect().contains("CLIENT script reload failed"));
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        Path remoteFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-missing-reload-hook.test"))
                .resolve(SyncedPack.encodeSyncId(syncId)).resolve("client_scripts/hud.js");
        assertNull(runtimeTrust.approvalFor(remoteFile), "a rejected bundle must not retain remote approval");
    }

    @Test
    void failedDisconnectReloadCannotRestoreServerPacksOrCredentials() {
        config("all", false);
        runtimeRoot.createScriptManager(ScriptType.CLIENT);
        String address = "srv-disconnect-reload-hook.test";
        String syncId = "packs:disconnect-reload-hook";
        String manifest = signed(syncId, "GLOBAL", "key-disconnect-reload-hook",
                "client_scripts/hud.js", "module.exports = 'disconnect';\n");
        SyncedPack pack = pack(syncId, "GLOBAL", manifest,
                "client_scripts/hud.js", "module.exports = 'disconnect';\n");
        PackSyncClient.installClientReloadHook(() -> runtimeRoot.reload(ScriptType.CLIENT).success());
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(pack));
        PackSyncTrustStore.get().trustServer(address);
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());
        var loaded = ScriptPackRegistry.get().serverCachePacks().getFirst();
        assertTrue(runtimeRoot.packRuntimeView(ScriptType.CLIENT).entries().stream()
                .anyMatch(entry -> entry.selector().equals("SERVER_CACHE:" + syncId)));
        var context = runtimeRoot.scriptManagerOf(ScriptType.CLIENT).activeContextForPackOwner();
        assertNotNull(context);
        var remote = new ScriptOwner(ScriptType.CLIENT, context, loaded.scriptIdPrefix(ScriptType.CLIENT) + "hud.js");
        var local = new ScriptOwner(ScriptType.CLIENT, context, "nekojs:client/local.js");

        PackSyncClient.installClientReloadHook(null);
        PackSyncClient.Outcome outcome = PackSyncClient.handleDisconnect(runtimeRoot);

        assertTrue(outcome.shouldDisconnect(), "disconnect must report a missing active-runtime reload hook");
        assertTrue(outcome.disconnect().contains("CLIENT script reload failed"));
        assertFalse(remote.isActive(), "legacy remote callbacks must be retired even when local reload fails");
        assertTrue(local.isActive(), "the local generation must stay available");
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty(),
                "leaving a server must clear the active registry even if local scripts fail");
        assertNull(runtimeTrust.approvalFor(ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(address))
                .resolve(SyncedPack.encodeSyncId(syncId)).resolve("client_scripts/hud.js")),
                "leaving a server must revoke runtime trust");
        PackSyncClient.installClientReloadHook(() -> true);
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).shouldDisconnect(),
                "a late bundle cannot use the old connection identity or hash list");
        assertNull(PackSyncClient.handleDisconnect(runtimeRoot).disconnect());
    }

    @Test
    void failedServerSwitchCannotReuseThePreviousConnection() {
        config("all", true);
        var first = "switch-failure.test:25565";
        var second = "switch-failure.test:25566";
        var pack = pack("packs:remote", "GLOBAL", "{\"id\":\"remote\"}", "client_scripts/hud.js", "hud()");
        installCountingReloadHook();
        PackSyncTrustStore.get().trustServer(first);
        assertNull(PackSyncClient.handleHashList(runtimeRoot, first, hashes(pack)).disconnect());
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());
        var script = ScriptPackRegistry.get().serverCachePacks().getFirst().root().resolve("client_scripts/hud.js");
        assertNotNull(runtimeTrust.approvalFor(script));

        PackSyncClient.installClientReloadHook(() -> false);
        assertTrue(PackSyncClient.handleHashList(runtimeRoot, second, hashes(pack)).shouldDisconnect());
        assertNull(runtimeTrust.approvalFor(script));
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        installCountingReloadHook();
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).shouldDisconnect());
        assertNull(PackSyncClient.handleHashList(runtimeRoot, second, hashes(pack)).disconnect());
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect().contains(second));
    }

    @Test
    void reloadFailureRejectsBundleAndRevokesSelectedRuntimeState() {
        config("all", false);
        PackSyncClient.installClientReloadHook(() -> false);
        String syncId = "packs:reload-failure";
        String manifest = signed(syncId, "GLOBAL", "key-reload-failure-" + System.nanoTime(),
                "client_scripts/hud.js", "module.exports = 'failure';\n");
        SyncedPack pack = pack(syncId, "GLOBAL", manifest,
                "client_scripts/hud.js", "module.exports = 'failure';\n");
        PackSyncClient.handleHashList(runtimeRoot, "srv-reload-failure.test", hashes(pack));
        PackSyncTrustStore.get().trustServer("srv-reload-failure.test");

        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertTrue(outcome.shouldDisconnect(), "a failed client reload must reject the bundle");
        assertTrue(outcome.disconnect().contains("CLIENT script reload failed"), outcome.disconnect());
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty(),
                "the selected server cache must not remain active after reload failure");
        Path remoteFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-reload-failure.test"))
                .resolve(SyncedPack.encodeSyncId(pack.syncId())).resolve("client_scripts/hud.js");
        assertNull(runtimeTrust.approvalFor(remoteFile),
                "remote credentials must be revoked with the rejected selection");
    }

    @Test
    void failedHashListDeactivationRestoresPreviousStateAndRejectsConnection() {
        config("all", false);
        String oldId = "packs:hash-list-old";
        String oldManifest = signed(oldId, "GLOBAL", "key-hash-list-old",
                "client_scripts/old.js", "module.exports = 'old';\n");
        SyncedPack oldPack = pack(oldId, "GLOBAL", oldManifest,
                "client_scripts/old.js", "module.exports = 'old';\n");
        PackSyncClient.installClientReloadHook(() -> true);
        PackSyncClient.handleHashList(runtimeRoot, "srv-hash-list.test", hashes(oldPack));
        PackSyncTrustStore.get().trustServer("srv-hash-list.test");
        assertFalse(PackSyncClient.handleBundle(runtimeRoot, List.of(oldPack)).shouldDisconnect());

        String newId = "packs:hash-list-new";
        SyncedPack newPack = pack(newId, "GLOBAL",
                signed(newId, "GLOBAL", "key-hash-list-new", "client_scripts/new.js", "new();\n"),
                "client_scripts/new.js", "new();\n");
        PackSyncClient.installClientReloadHook(() -> false);

        PackSyncClient.Outcome outcome = PackSyncClient.handleHashList(
                runtimeRoot, "srv-hash-list.test", hashes(newPack));

        assertTrue(outcome.shouldDisconnect(), "a rejected deactivation must disconnect the client");
        assertTrue(outcome.disconnect().contains("deactivation"));
        assertEquals(1, ScriptPackRegistry.get().serverCachePacks().size(),
                "the previous active registry must be restored");
        Path oldFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-hash-list.test"))
                .resolve(SyncedPack.encodeSyncId(oldId)).resolve("client_scripts/old.js");
        assertNotNull(runtimeTrust.approvalFor(oldFile),
                "the previous remote credential must be restored");

        // The old hash list/address state was restored as well: the old bundle is still accepted
        // after the connection-level failure is cleared.
        PackSyncClient.installClientReloadHook(() -> true);
        assertFalse(PackSyncClient.handleBundle(runtimeRoot, List.of(oldPack)).shouldDisconnect());
    }

    @Test
    void failedReplacementRestoresThePreviousActiveRegistryAndCredentials() {
        config("all", false);
        String syncId = "packs:reload-rollback";
        String manifest = signed(syncId, "GLOBAL", "key-reload-rollback-" + System.nanoTime(),
                "client_scripts/hud.js", "module.exports = 'rollback';\n");
        SyncedPack pack = pack(syncId, "GLOBAL", manifest,
                "client_scripts/hud.js", "module.exports = 'rollback';\n");
        PackSignatureVerifier.Result signatureResult = PackSignatureVerifier.verify(
                pack.syncId(), pack.scopeName(), pack.manifestJson(), pack.files(), true,
                PackSyncTrustStore.get().forServer("srv-reload-rollback.test"));
        assertTrue(signatureResult.valid(), signatureResult.reason());
        PackSyncClient.installClientReloadHook(() -> true);
        PackSyncClient.handleHashList(runtimeRoot, "srv-reload-rollback.test", hashes(pack));
        PackSyncTrustStore.get().trustServer("srv-reload-rollback.test");
        PackSyncClient.Outcome initial = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));
        assertFalse(initial.shouldDisconnect(), initial.disconnect());

        PackSyncClient.installClientReloadHook(() -> false);
        PackSyncClient.handleHashList(runtimeRoot, "srv-reload-rollback.test", hashes(pack));
        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertTrue(outcome.shouldDisconnect());
        assertEquals(1, ScriptPackRegistry.get().serverCachePacks().size(),
                "a failed replacement must leave the old active registry when the old runtime remains live");
        Path remoteFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-reload-rollback.test"))
                .resolve(SyncedPack.encodeSyncId(pack.syncId())).resolve("client_scripts/hud.js");
        assertNotNull(runtimeTrust.approvalFor(remoteFile),
                 "the old active runtime credential must be restored with the registry");
    }

    @Test
    void failedSameBucketReplacementRestoresOldPhysicalFilesAndRuntime() throws Exception {
        config("all", false);
        String address = "srv-same-bucket-rollback.test";
        String syncId = "packs:same-bucket-rollback";
        KeyPair keyPair = PackSigner.generateKeyPair();
        SyncedPack oldPack = pack(syncId, "GLOBAL",
                signed(keyPair, syncId, "GLOBAL", "key-same-bucket",
                        "client_scripts/hud.js", "module.exports = 'old';\n"),
                "client_scripts/hud.js", "module.exports = 'old';\n");
        SyncedPack replacement = pack(syncId, "GLOBAL",
                signed(keyPair, syncId, "GLOBAL", "key-same-bucket",
                        "client_scripts/hud.js", "module.exports = 'replacement';\n"),
                "client_scripts/hud.js", "module.exports = 'replacement';\n");

        PackSyncClient.installClientReloadHook(() -> true);
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(oldPack));
        PackSyncTrustStore.get().trustServer(address);
        PackSyncClient.Outcome installed = PackSyncClient.handleBundle(runtimeRoot, List.of(oldPack));
        assertFalse(installed.shouldDisconnect(), installed::disconnect);

        PackSyncClient.installClientReloadHook(() -> false);
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(replacement));
        assertEquals(1, ScriptPackRegistry.get().serverCachePacks().size(),
                "same-bucket replacement must keep the old active set pending bundle validation");
        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(replacement));

        assertTrue(outcome.shouldDisconnect());
        Path bucket = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(address));
        Path oldFile = bucket.resolve(SyncedPack.encodeSyncId(syncId)).resolve("client_scripts/hud.js");
        assertEquals("module.exports = 'old';\n", Files.readString(oldFile),
                "reload failure must restore the previous same-bucket physical file");
        assertEquals(1, ScriptPackRegistry.get().serverCachePacks().size());
        assertEquals(oldFile.getParent().getParent(), ScriptPackRegistry.get().serverCachePacks().get(0).root(),
                "old active registry must be restored");
        assertNotNull(runtimeTrust.approvalFor(oldFile),
                "the previous remote approval must be restored for the old physical file");

        // The restored hash-list state must still describe the old active bundle.
        PackSyncClient.installClientReloadHook(() -> true);
        PackSyncClient.Outcome restored = PackSyncClient.handleBundle(runtimeRoot, List.of(oldPack));
        assertFalse(restored.shouldDisconnect(), restored.disconnect());
    }

    @Test
    void commitFailureAfterClientReloadCompensatesTheOldRuntime() throws Exception {
        config("all", false);
        String address = "srv-commit-failure.test";
        String syncId = "packs:commit-failure";
        KeyPair keyPair = PackSigner.generateKeyPair();
        SyncedPack oldPack = pack(syncId, "GLOBAL",
                signed(keyPair, syncId, "GLOBAL", "key-commit-failure",
                        "client_scripts/hud.js", "module.exports = 'old';\n"),
                "client_scripts/hud.js", "module.exports = 'old';\n");
        SyncedPack replacement = pack(syncId, "GLOBAL",
                signed(keyPair, syncId, "GLOBAL", "key-commit-failure",
                        "client_scripts/hud.js", "module.exports = 'new';\n"),
                "client_scripts/hud.js", "module.exports = 'new';\n");

        installCountingReloadHook();
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(oldPack));
        PackSyncTrustStore.get().trustServer(address);
        assertFalse(PackSyncClient.handleBundle(runtimeRoot, List.of(oldPack)).shouldDisconnect());

        PackSyncClient.handleHashList(runtimeRoot, address, hashes(replacement));
        ServerPackCache.failNextCommitForTests(new IOException("deterministic commit failure"));
        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(replacement));

        assertTrue(outcome.shouldDisconnect());
        assertEquals(3, reloads.get(),
                "new reload plus compensating old-generation reload must both be observable");
        Path oldFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(address))
                .resolve(SyncedPack.encodeSyncId(syncId)).resolve("client_scripts/hud.js");
        assertEquals("module.exports = 'old';\n", Files.readString(oldFile));
        assertEquals(oldFile.getParent().getParent(), ScriptPackRegistry.get().serverCachePacks().get(0).root());
        assertNotNull(runtimeTrust.approvalFor(oldFile));
    }

    @Test
    void successfulActivationAuthorizesRuntimeCacheAndDisconnectRevokesIt() throws Exception {
        config("all", false);
        installCountingReloadHook();
        String manifest = signed("packs:runtime", "GLOBAL", "key-runtime");
        SyncedPack pack = pack("packs:runtime", "GLOBAL", manifest,
                "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-runtime.test", hashes(pack));
        PackSyncTrustStore.get().trustServer("srv-runtime.test");

        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());

        Path remoteFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-runtime.test"))
                .resolve(SyncedPack.encodeSyncId("packs:runtime"))
                .resolve("client_scripts/hud.js");
        NekoModulePipelineCache cache = new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilersPoint.createBundledRegistry(), SandboxConfig.defaultConfig()),
                new SourceMapRegistry(NekoJSPaths.get().root()),
                new NekoEsmVirtualModuleRegistry(NekoJSPaths.get().root()),
                runtimeTrust);
        try {
            assertEquals(NekoTrustApprovedSource.Kind.REMOTE_AUTHORIZED,
                    runtimeTrust.approvalFor(remoteFile).kind());
            assertNotNull(cache.prepare(remoteFile), "the currently authorized source must remain executable");

            PackSyncClient.handleDisconnect(runtimeRoot);

            Exception denied = Assertions.assertThrows(Exception.class,
                    () -> cache.prepare(remoteFile));
            NekoModuleError staged = Assertions.assertInstanceOf(NekoModuleError.class, denied);
            assertEquals(NekoModuleError.Stage.PREPARE, staged.stage());
            assertEquals(NekoModuleError.OWNER_PACK_TRUST, staged.owner());
            assertTrue(staged.sourcePath().replace('\\', '/').endsWith("hud.js"), staged.detail());
        } finally {
            cache.clear();
        }
    }

    @Test
    void replacingBundleRejectsOldAndStaleFilesButAllowsCurrentSource() throws Exception {
        config("all", false);
        installCountingReloadHook();
        String oldManifest = signed("packs:stale-old", "GLOBAL", "key-stale-old",
                "client_scripts/old.js", "module.exports = 'old';\n");
        SyncedPack oldPack = pack("packs:stale-old", "GLOBAL", oldManifest,
                "client_scripts/old.js", "module.exports = 'old';\n");
        PackSyncClient.handleHashList(runtimeRoot, "srv-stale.test", hashes(oldPack));
        PackSyncTrustStore.get().trustServer("srv-stale.test");
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(oldPack)).disconnect());

        String newManifest = signed("packs:stale-new", "GLOBAL", "key-stale-new",
                "client_scripts/new.js", "module.exports = 'new';\n");
        SyncedPack newPack = pack("packs:stale-new", "GLOBAL", newManifest,
                "client_scripts/new.js", "module.exports = 'new';\n");
        PackSyncClient.handleHashList(runtimeRoot, "srv-stale.test", hashes(newPack));
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(newPack)).disconnect());

        Path bucket = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-stale.test"));
        Path oldDir = bucket.resolve(SyncedPack.encodeSyncId(oldPack.syncId()));
        Path newDir = bucket.resolve(SyncedPack.encodeSyncId(newPack.syncId()));
        Path oldFile = oldDir.resolve("client_scripts/old.js");
        Path newFile = newDir.resolve("client_scripts/new.js");
        assertTrue(Files.isRegularFile(oldFile), "the old cache file is intentionally retained");
        List<ScriptPack> active = ScriptPackRegistry.get().serverCachePacks();
        assertEquals(1, active.size(), "the active registry must contain only the current syncId set");
        assertEquals(newDir, active.get(0).root(),
                "the current syncId directory must be active");
        assertFalse(active.stream().anyMatch(pack -> pack.root().equals(oldDir)),
                "retained stale cache directories must not become active packs");

        NekoModulePipelineCache cache = new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilersPoint.createBundledRegistry(), SandboxConfig.defaultConfig()),
                new SourceMapRegistry(NekoJSPaths.get().root()),
                new NekoEsmVirtualModuleRegistry(NekoJSPaths.get().root()),
                runtimeTrust);
        try {
            assertNotNull(cache.prepare(newFile), "the current bundle source must be executable");
            Exception denied = Assertions.assertThrows(Exception.class,
                    () -> cache.prepare(oldFile));
            NekoModuleError staged = Assertions.assertInstanceOf(NekoModuleError.class, denied);
            assertEquals(NekoModuleError.Stage.PREPARE, staged.stage());
            assertEquals(NekoModuleError.OWNER_PACK_TRUST, staged.owner());
        } finally {
            cache.clear();
        }
    }

    @Test
    void switchingServerBucketsRevokesPreviousRuntimeSourcesBeforeActivatingNext() throws Exception {
        config("all", false);
        installCountingReloadHook();
        String firstAddress = "srv-switch.test:25565";
        String secondAddress = "srv-switch.test:25566";
        assertNotEquals(PackSyncTrustStore.bucketFor(firstAddress), PackSyncTrustStore.bucketFor(secondAddress));

        String firstManifest = signed("packs:switch-first", "GLOBAL", "shared-key-id",
                "client_scripts/first.js", "module.exports = 'first';\n");
        SyncedPack first = pack("packs:switch-first", "GLOBAL", firstManifest,
                "client_scripts/first.js", "module.exports = 'first';\n");
        PackSyncClient.handleHashList(runtimeRoot, firstAddress, hashes(first));
        PackSyncTrustStore.get().trustServer(firstAddress);
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(first)).disconnect());

        String secondManifest = signed("packs:switch-second", "GLOBAL", "shared-key-id",
                "client_scripts/second.js", "module.exports = 'second';\n");
        SyncedPack second = pack("packs:switch-second", "GLOBAL", secondManifest,
                "client_scripts/second.js", "module.exports = 'second';\n");
        PackSyncClient.handleHashList(runtimeRoot, secondAddress, hashes(second));
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty(),
                "changing server buckets must deactivate the previous active set first");
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of(second)).disconnect()
                        .contains("/nekojs trust " + secondAddress),
                "another port must request its own trust and must not inherit the first server's signing key");
        PackSyncTrustStore.get().trustServer(secondAddress);
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(second)).disconnect());

        Path firstFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(firstAddress))
                .resolve(SyncedPack.encodeSyncId(first.syncId())).resolve("client_scripts/first.js");
        Path secondFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(secondAddress))
                .resolve(SyncedPack.encodeSyncId(second.syncId())).resolve("client_scripts/second.js");
        NekoModulePipelineCache cache = new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilersPoint.createBundledRegistry(), SandboxConfig.defaultConfig()),
                new SourceMapRegistry(NekoJSPaths.get().root()),
                new NekoEsmVirtualModuleRegistry(NekoJSPaths.get().root()),
                runtimeTrust);
        try {
            assertNotNull(cache.prepare(secondFile), "the current server bucket remains authorized");
            Exception denied = Assertions.assertThrows(Exception.class,
                    () -> cache.prepare(firstFile));
            NekoModuleError staged = Assertions.assertInstanceOf(NekoModuleError.class, denied);
            assertEquals(NekoModuleError.OWNER_PACK_TRUST, staged.owner());
        } finally {
            cache.clear();
        }
    }

    @Test
    void hashMismatchAfterPersistDisconnects() {
        config("all", false);
        String manifest = signed("packs:demo", "GLOBAL", "key-mismatch");
        SyncedPack pack = pack("packs:demo", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");
        // Tampered hash list: the expected hash does not match the bundle content, and the rescan after
        // writing catches it.
        List<PackSyncClient.HashEntry> wrong = List.of(new PackSyncClient.HashEntry("packs:demo", "deadbeef"));
        PackSyncClient.handleHashList(runtimeRoot, "srv-mismatch.test", wrong);

        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertTrue(outcome.shouldDisconnect());
        assertTrue(outcome.disconnect().contains("integrity check failed"));
    }

    @Test
    void hashOnlyClientNeverExecutesAndEmptyListClears() {
        config("all", false);
        installCountingReloadHook();
        String manifest = signed("packs:demo", "GLOBAL", "key-hashonly");
        SyncedPack pack = pack("packs:demo", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-hashonly.test", hashes(pack));
        PackSyncTrustStore.get().trustServer("srv-hashonly.test");
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());
        assertEquals(1, ScriptPackRegistry.get().serverCachePacks().size());

        // Switching to hashOnly deactivates existing packs and ignores new bundles.
        config("hashOnly", false);
        PackSyncClient.handleHashList(runtimeRoot, "srv-hashonly.test", hashes(pack));
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        assertEquals(2, reloads.get());
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());

        // An empty manifest must not trigger another reload once no packs are active.
        PackSyncClient.handleHashList(runtimeRoot, "srv-hashonly.test", List.of());
        assertEquals(2, reloads.get());
    }

    @Test
    void clientModeOffIgnoresEverything() {
        config("off", false);
        installCountingReloadHook();
        String manifest = "{\"id\": \"demo\", \"version\": \"1.0.0\"}";
        SyncedPack pack = pack("packs:demo", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");

        PackSyncClient.handleHashList(runtimeRoot, "srv-off.test", hashes(pack));
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());

        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        assertEquals(0, reloads.get());
    }

    @Test
    void invalidManifestRejectedWithReasonInTrustResult() {
        config("all", true); // rejection must come from manifest validity, not the signature policy
        installCountingReloadHook();
        String garbage = "not a json object";
        SyncedPack pack = pack("packs:garbage", "GLOBAL", garbage, "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-badpack.test", hashes(pack));

        PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

        assertTrue(outcome.shouldDisconnect(), "a non-JSON manifest must be rejected");
        assertTrue(outcome.disconnect().contains("manifest"),
                "the rejection reason must enter the pack trust result: " + outcome.disconnect());
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        assertEquals(0, reloads.get());
        Path cached = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-badpack.test"))
                .resolve(SyncedPack.encodeSyncId("packs:garbage"));
        assertFalse(Files.isDirectory(cached), "a rejected manifest must not be activated on disk");
    }

    @Test
    void oversizedBundleRejectionsCarryTheLimitReason() {
        config("all", false);
        installCountingReloadHook();

        // 1) pack count over the per-bundle limit
        List<SyncedPack> tooMany = new ArrayList<>();
        List<PackSyncClient.HashEntry> tooManyHashes = new ArrayList<>();
        for (int i = 0; i <= PackSyncClient.MAX_PACKS_PER_BUNDLE; i++) {
            SyncedPack p = pack("packs:many-" + i, "GLOBAL",
                    "{\"id\": \"demo\", \"version\": \"1.0.0\"}", "client_scripts/hud.js", "hud()");
            tooMany.add(p);
            tooManyHashes.add(new PackSyncClient.HashEntry(p.syncId(), p.hash()));
        }
        PackSyncClient.handleHashList(runtimeRoot, "srv-too-many.test", tooManyHashes);
        PackSyncClient.Outcome countOutcome = PackSyncClient.handleBundle(runtimeRoot, tooMany);
        assertTrue(countOutcome.shouldDisconnect());
        assertTrue(countOutcome.disconnect().contains("too many packs"), countOutcome.disconnect());

        // 2) single file over the per-file limit
        SyncedPack hugeFile = new SyncedPack("packs:huge-file", "GLOBAL", null,
                "{\"id\": \"demo\", \"version\": \"1.0.0\"}",
                List.of(new PackContentFile("client_scripts/huge.bin",
                        new byte[PackSyncClient.MAX_FILE_BYTES + 1])));
        PackSyncClient.handleHashList(runtimeRoot, "srv-huge-file.test", List.of(
                new PackSyncClient.HashEntry(hugeFile.syncId(), "00")));
        PackSyncClient.Outcome fileOutcome = PackSyncClient.handleBundle(runtimeRoot, List.of(hugeFile));
        assertTrue(fileOutcome.shouldDisconnect());
        assertTrue(fileOutcome.disconnect().contains("file too large"), fileOutcome.disconnect());

        // 3) manifest over the manifest size limit
        String oversizedManifest = "{\"id\": \"demo\", \"note\": \""
                + "x".repeat(PackSyncClient.MAX_MANIFEST_BYTES) + "\"}";
        SyncedPack hugeManifest = pack("packs:huge-manifest", "GLOBAL",
                oversizedManifest, "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-huge-manifest.test", List.of(
                new PackSyncClient.HashEntry(hugeManifest.syncId(), "00")));
        PackSyncClient.Outcome manifestOutcome = PackSyncClient.handleBundle(runtimeRoot, List.of(hugeManifest));
        assertTrue(manifestOutcome.shouldDisconnect());
        assertTrue(manifestOutcome.disconnect().contains("manifest too large"), manifestOutcome.disconnect());

        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        assertEquals(0, reloads.get(), "no rejected bundle may trigger a client reload");
    }

    @Test
    void rejectedBundleDoesNotOverwriteExistingLocalGlobalPack(@TempDir Path localPacksRoot) throws Exception {
        config("all", false);
        installCountingReloadHook();
        // Local GLOBAL pack "demo": protected user data that remote-pack rejection paths must not touch
        Path localPackDir = localPacksRoot.resolve("demo");
        Files.createDirectories(localPackDir.resolve("client_scripts"));
        Files.writeString(localPackDir.resolve("manifest.json"), "{\"id\": \"demo\"}");
        Files.writeString(localPackDir.resolve("client_scripts/local.js"), "// local\n");
        ScriptPackRegistry.get().refreshGlobalPacks(localPacksRoot);
        try {
            // Remote pack with a mismatching hash (same syncId packs:demo) — caught by the post-write rescan
            String manifest = signed("packs:demo", "GLOBAL", "key-local-overwrite");
            SyncedPack pack = pack("packs:demo", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");
            PackSyncClient.handleHashList(runtimeRoot, "srv-overwrite.test", List.of(
                    new PackSyncClient.HashEntry(pack.syncId(), "deadbeef")));

            PackSyncClient.Outcome outcome = PackSyncClient.handleBundle(runtimeRoot, List.of(pack));

            assertTrue(outcome.shouldDisconnect());
            assertTrue(outcome.disconnect().contains("integrity check failed"));
            assertEquals("// local\n", Files.readString(localPackDir.resolve("client_scripts/local.js")),
                    "a rejected remote pack must not overwrite existing local pack files");
            assertEquals("{\"id\": \"demo\"}", Files.readString(localPackDir.resolve("manifest.json")));
            assertEquals(1, ScriptPackRegistry.get().globalPacks().size());
            assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        } finally {
            ScriptPackRegistry.get().refreshGlobalPacks();
        }
    }

    @Test
    void emptyHashListUnloadsActiveSetAndRetainsRegenerableCacheFiles() throws Exception {
        config("all", false);
        installCountingReloadHook();
        String manifest = signed("packs:clearable", "GLOBAL", "key-clearable");
        SyncedPack pack = pack("packs:clearable", "GLOBAL", manifest, "client_scripts/hud.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, "srv-clearable.test", hashes(pack));
        PackSyncTrustStore.get().trustServer("srv-clearable.test");
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());
        Path cachedFile = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor("srv-clearable.test"))
                .resolve(SyncedPack.encodeSyncId("packs:clearable")).resolve("client_scripts/hud.js");
        assertTrue(Files.isRegularFile(cachedFile));

        // Server clears its pack set (empty hash list): unload the active set and reload; cache files are regenerable and stay per the convention
        PackSyncClient.Outcome outcome = PackSyncClient.handleHashList(runtimeRoot, "srv-clearable.test", List.of());

        assertNull(outcome.disconnect(), outcome.disconnect());
        assertTrue(ScriptPackRegistry.get().serverCachePacks().isEmpty());
        assertEquals(2, reloads.get(), "activation reload plus unload reload");
        assertTrue(Files.isRegularFile(cachedFile),
                "server pack cache files are regenerable from a later bundle and must be retained");
    }

    @Test
    void remoteAddressNormalizationIsSharedAndStable() {
        assertEquals("play.example.com:25566",
                PackSyncClient.normalizeRemoteAddress(InetSocketAddress.createUnresolved("PLAY.Example.COM", 25566)));
        assertNull(PackSyncClient.normalizeRemoteAddress(null));
        SocketAddress opaque = new SocketAddress() {
            @Override public String toString() {
                return "channel-local";
            }
        };
        assertNull(PackSyncClient.normalizeRemoteAddress(opaque));
        // Normalization agrees with bucket computation (both casings of one address share a bucket)
        assertEquals(PackSyncTrustStore.bucketFor("play.example.com"),
                PackSyncTrustStore.bucketFor(
                        PackSyncClient.normalizeRemoteAddress(InetSocketAddress.createUnresolved("PLAY.Example.COM", 25565))));
    }

    /* ================= Helpers ================= */

    private static NekoRuntimeRoot runtimeRoot(NekoRuntimeTrustContext trustContext, Engine engine) {
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        NekoModulePipelineCache cache = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()), trustContext);
        IPluginRuntime plugins = (IPluginRuntime) Proxy.newProxyInstance(
                PackSyncClientTest.class.getClassLoader(), new Class<?>[]{IPluginRuntime.class},
                new EmptyPluginRuntime());
        NekoCoreContext core = new NekoCoreContext(
                engine, config, ClassFilter.INSTANCE, new DefaultErrorTracker(paths, config));
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(
                core, paths, plugins, cache);
        var properties = new ScriptPropertyRegistry.Impl();
        properties.register(ScriptProperty.AFTER);
        properties.register(ScriptProperty.MODLOADED);
        properties.register(ScriptProperty.DISABLE);
        properties.register(ScriptProperty.PRIORITY);
        properties.freeze();
        return new NekoRuntimeRoot(core, plugins, ScriptEventBridge.EMPTY,
                properties, sandboxFactory, cache, trustContext);
    }

    private static final class EmptyPluginRuntime implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            Class<?> returnType = method.getReturnType();
            if (returnType == boolean.class) return false;
            if (returnType == int.class) return 0;
            if (returnType == long.class) return 0L;
            if (returnType == void.class) return null;
            if (returnType == Map.class) return Map.of();
            if (returnType == List.class) return List.of();
            if (returnType == Set.class) return Set.of();
            if (returnType == Collection.class) return List.of();
            if (returnType == Optional.class) return Optional.empty();
            return null;
        }
    }

    @Test
    void signedMixedPackRunsClientEntryOnFirstJoinAndCacheHit(@TempDir Path server) throws Exception {
        config("all", false);
        Path root = server.resolve("wallet");
        Files.createDirectories(root.resolve("client_scripts"));
        Files.createDirectories(root.resolve("server_scripts"));
        Files.writeString(root.resolve("manifest.json"), """
                {"formatVersion":1,"id":"wallet","version":"1.0.0",
                 "entries":{"server":["main.js"],"client":["hud.js"]},
                 "capabilities":{"server":{"provides":["wallet"]}}}
                """);
        Files.writeString(root.resolve("client_scripts/hud.js"), "global.ready = true;");
        Files.writeString(root.resolve("server_scripts/main.js"), "Pack.provide('wallet', () => 42);");
        PackSigner.signClient("sample", PackSigner.generateKeyPair(), ScriptPackScope.GLOBAL, root);
        var registry = ScriptPackRegistry.get();
        registry.refreshGlobalPacks(server);
        List<SyncedPack> offered;
        try {
            offered = PackSyncServer.collectSyncPacks();
        } finally {
            registry.refreshGlobalPacks();
        }
        assertEquals(1, offered.size());
        var pack = offered.getFirst();
        assertEquals(List.of("client_scripts/hud.js"), pack.files().stream().map(PackContentFile::relativePath).toList());

        var type = ScriptType.CLIENT;
        runtimeRoot.createScriptManager(type);
        PackSyncClient.installClientReloadHook(() -> runtimeRoot.reload(type).success());
        String address = "signed-mixed.test:25566";
        assertTrue(PackSyncTrustStore.get().trustServer(address));
        for (int join = 0; join < 2; join++) {
            assertNull(PackSyncClient.handleHashList(runtimeRoot, address, hashes(pack)).disconnect());
            assertEquals(join == 0 ? 1L : 0L, PackSyncClient.cacheMissMask());
            assertNull(PackSyncClient.handleBundle(runtimeRoot, join == 0 ? offered : List.of()).disconnect());
            assertTrue(runtimeRoot.packActivations(type).stream().anyMatch(entry ->
                    entry.selector().equals("SERVER_CACHE:packs:wallet") && entry.status().equals("ACTIVE")));
            Path file = registry.serverCachePacks().getFirst().root().resolve("client_scripts/hud.js");
            assertEquals("sample", runtimeTrust.approvalFor(file).keyId());
            assertNull(PackSyncClient.handleDisconnect(runtimeRoot).disconnect());
            assertNull(runtimeTrust.approvalFor(file));
            assertTrue(registry.serverCachePacks().isEmpty());
        }
    }

    @Test
    void cacheNegotiationReusesOnlyMatchingPacksAndPreservesTheirFiles() throws Exception {
        config("all", false);
        installCountingReloadHook();
        String address = "cache-verified.test";
        String path = "client_scripts/hud.js";
        var stable = pack("packs:hud", "GLOBAL", signed("packs:hud", "GLOBAL", "hud-key"), path, "hud()");
        var pair = PackSigner.generateKeyPair();
        var world = pack("worldpacks:map", "WORLD",
                signed(pair, "worldpacks:map", "WORLD", "map-key", path, "map()"), path, "map()");
        var hashes = List.of(hashes(stable).getFirst(), hashes(world).getFirst());
        PackSyncTrustStore.get().trustServer(address);
        assertNull(PackSyncClient.handleHashList(runtimeRoot, address, hashes).disconnect());
        assertEquals(3L, PackSyncClient.cacheMissMask());
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(stable, world)).disconnect());
        assertNull(PackSyncClient.handleDisconnect(runtimeRoot).disconnect());
        Path file = ServerPackCache.bucketDir(PackSyncTrustStore.bucketFor(address))
                .resolve(SyncedPack.encodeSyncId(stable.syncId())).resolve(path);
        var stamp = Files.getLastModifiedTime(Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(10000)));
        assertNull(PackSyncClient.handleHashList(runtimeRoot, address, hashes).disconnect());
        assertEquals(0L, PackSyncClient.cacheMissMask());
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of()).disconnect());
        assertEquals(2, ScriptPackRegistry.get().serverCachePacks().size());
        assertNotNull(runtimeTrust.approvalFor(file));
        assertEquals(stamp, Files.getLastModifiedTime(file));
        assertNull(PackSyncClient.handleDisconnect(runtimeRoot).disconnect());

        var changed = pack("worldpacks:map", "WORLD",
                signed(pair, "worldpacks:map", "WORLD", "map-key", path, "map(2)"), path, "map(2)");
        var updated = List.of(hashes(stable).getFirst(), hashes(changed).getFirst());
        assertNull(PackSyncClient.handleHashList(runtimeRoot, address, updated).disconnect());
        assertEquals(2L, PackSyncClient.cacheMissMask());
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(changed)).disconnect());
        assertEquals(2, ScriptPackRegistry.get().serverCachePacks().size());
        assertEquals(stamp, Files.getLastModifiedTime(file));
        assertNull(PackSyncClient.handleDisconnect(runtimeRoot).disconnect());

        assertNull(PackSyncClient.handleHashList(runtimeRoot, address, updated).disconnect());
        assertEquals(0L, PackSyncClient.cacheMissMask());
        Files.writeString(file, "changed()");
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of()).shouldDisconnect());
        assertNull(runtimeTrust.approvalFor(file));
        assertNull(PackSyncClient.handleHashList(runtimeRoot, address, updated).disconnect());
        assertEquals(1L, PackSyncClient.cacheMissMask(), "changed local content must be requested again");
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(stable)).disconnect());
    }

    @Test
    void cacheHitMustPassTheCurrentSignaturePolicyAndRequiresANewQuery() {
        config("all", true);
        installCountingReloadHook();
        String address = "cache-policy.test";
        PackSyncTrustStore.get().trustServer(address);
        var pack = pack("packs:unsigned", "GLOBAL", "{\"id\":\"unsigned\"}", "client_scripts/main.js", "hud()");
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(pack));
        assertNull(PackSyncClient.handleBundle(runtimeRoot, List.of(pack)).disconnect());
        assertNull(PackSyncClient.handleDisconnect(runtimeRoot).disconnect());
        config("all", false);
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(pack));
        assertEquals(0L, PackSyncClient.cacheMissMask());
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of()).disconnect().contains("unsigned"));
        config("all", true);
        PackSyncClient.handleHashList(runtimeRoot, address, hashes(pack));
        assertTrue(PackSyncClient.handleBundle(runtimeRoot, List.of()).shouldDisconnect(),
                "an incomplete legacy bundle must not reuse the cache");
    }

    private void config(String packSyncMode, boolean allowUnsigned) {
        ClassFilter.INSTANCE.updateConfig(new SandboxConfig(
            false, false, false, false, true, true, false, true,
            packSyncMode, allowUnsigned, false));
    }

    private void installCountingReloadHook() {
        reloads.set(0);
        PackSyncClient.installClientReloadHook(() -> {
            reloads.incrementAndGet();
            return true;
        });
    }

    private static List<PackSyncClient.HashEntry> hashes(SyncedPack pack) {
        return List.of(new PackSyncClient.HashEntry(pack.syncId(), pack.hash()));
    }

    private static SyncedPack pack(String syncId, String scope, String manifestJson, String path, String content) {
        List<PackContentFile> files = List.of(new PackContentFile(path, content.getBytes()));
        return SyncedPack.of(
            syncId, scope,
            PackHasher.hash(manifestJson.getBytes(StandardCharsets.UTF_8), files),
            manifestJson, files);
    }

    private static String signed(String syncId, String scope, String keyId) {
        return signed(syncId, scope, keyId, "client_scripts/hud.js", "hud()");
    }

    private static String signed(String syncId, String scope, String keyId, String path, String content) {
        KeyPair keyPair = PackSigner.generateKeyPair();
        return signed(keyPair, syncId, scope, keyId, path, content);
    }

    private static String signed(KeyPair keyPair, String syncId, String scope, String keyId,
                                 String path, String content) {
        String id = syncId.substring(syncId.indexOf(':') + 1);
        String unsigned = "{\"id\": \"" + id + "\", \"version\": \"1.0.0\"}";
        List<PackContentFile> files = List.of(new PackContentFile(path, content.getBytes()));
        JsonObject signature = PackSigner.sign(keyId, keyPair, syncId, scope, unsigned, files);
        JsonObject root = JsonParser.parseString(unsigned).getAsJsonObject();
        root.add("signature", signature);
        return root.toString();
    }
}
