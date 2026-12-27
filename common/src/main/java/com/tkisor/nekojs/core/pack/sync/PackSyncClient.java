package com.tkisor.nekojs.core.pack.sync;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;

import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.pack.ScriptPackManifest;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/// Handles remote pack sync on the client main thread. During configuration the network
/// handler calls [#prepareMainThreadWork] before scheduling work, then [#awaitMainThreadWork]
/// to delay registry sync until [#completeMainThreadWork] or the wait times out.
///
/// Client modes `off` and `hashOnly` skip remote execution. Pack or trust rejection returns
/// an [Outcome] carrying the disconnect reason.
public final class PackSyncClient {

    /// Limits on bundle counts and byte sizes before staging.
    public static final int MAX_PACKS_PER_BUNDLE = Long.SIZE;
    public static final int MAX_HASH_ENTRIES = 256;
    public static final int MAX_PATH_LENGTH = 512;
    public static final int MAX_FILES_PER_PACK = 4096;
    public static final int MAX_FILE_BYTES = 8 * 1024 * 1024;
    public static final int MAX_MANIFEST_BYTES = 256 * 1024;
    public static final long MAX_TOTAL_BUNDLE_BYTES = 64L * 1024 * 1024;

    /**
     * Limit on how long to wait for main-thread work, so a deadlocked main thread cannot hang the
     * network thread forever.
     */
    private static final long MAIN_THREAD_WAIT_SECONDS = 30;

    /** CLIENT script reload hook installed by the platform: a guarded root.reload(CLIENT) wrapper from the loader entry. */
    private static volatile BooleanSupplier clientReloadHook;

    private static volatile CountDownLatch mainThreadLatch;

    /**
     * Sync session state for the current connection, shared by the hash manifest handler and the bundle
     * handler.
     */
    private static String activeBucket;
    private static String activeAddress;
    private static Map<String, String> expectedHashes = Map.of();
    // Valid only for the next negotiated bundle on this connection. Keep no file bytes between packets.
    private static Set<String> pendingCacheHits = Set.of();
    /** Previous active state retained while a same-bucket replacement bundle is pending. */
    private static ActiveState pendingRollbackState;

    private PackSyncClient() {}

    public static void installClientReloadHook(BooleanSupplier hook) {
        clientReloadHook = hook;
    }

    /** Called on the network thread: registers a latch that the main-thread task completes through
     * {@link #completeMainThreadWork}. */
    public static void prepareMainThreadWork() {
        mainThreadLatch = new CountDownLatch(1);
    }

    /** Called in the finally block of the main-thread task. */
    public static void completeMainThreadWork() {
        CountDownLatch latch = mainThreadLatch;
        if (latch != null) latch.countDown();
    }

    /** Called on the network thread: blocks until the main-thread task finishes, or logs a WARN and
     * continues when the wait times out. */
    public static void awaitMainThreadWork() {
        CountDownLatch latch = mainThreadLatch;
        if (latch == null) return;
        try {
            if (!latch.await(MAIN_THREAD_WAIT_SECONDS, TimeUnit.SECONDS)) {
                NekoJS.LOGGER.warn("Pack sync main-thread work did not complete within {}s, continuing", MAIN_THREAD_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            mainThreadLatch = null;
        }
    }

    /* ================= Hash list ================= */

    /// Records the expected hashes on the main thread. An empty list or `hashOnly` deactivates
    /// remote packs and reloads client scripts if any packs were removed.
    public static synchronized Outcome handleHashList(NekoRuntimeRoot runtimeRoot,
                                                      String serverAddress, List<HashEntry> entries) {
        pendingCacheHits = Set.of();
        if (clientModeOff() || clientModeHashOnly()) return handleDisconnect(runtimeRoot);
        String nextAddress;
        try {
            nextAddress = PackSyncTrustStore.normalizeAddress(serverAddress);
        } catch (IllegalArgumentException invalid) {
            handleDisconnect(runtimeRoot);
            return Outcome.disconnect("NekoJS remote script pack rejected: invalid server address");
        }
        String nextBucket = PackSyncTrustStore.bucketFor(nextAddress);
        Map<String, String> hashes = new LinkedHashMap<>();
        for (HashEntry entry : entries) {
            hashes.put(entry.syncId(), entry.hash());
        }
        boolean connectionChanged = !nextAddress.equals(activeAddress) || !nextBucket.equals(activeBucket);
        if (connectionChanged && activeBucket != null) {
            Outcome closed = handleDisconnect(runtimeRoot);
            if (closed.shouldDisconnect()) return closed;
        }
        ActiveState previousState = pendingRollbackState != null ? pendingRollbackState : activeState();
        Map<String, String> priorExpected = pendingRollbackState != null
                ? pendingRollbackState.expectedHashes() : expectedHashes;
        boolean activeSetChanged = !priorExpected.equals(hashes);
        activeAddress = nextAddress;
        activeBucket = nextBucket;
        expectedHashes = hashes;
        // Keep the running packs available for rollback only when the server and pack directories match.
        boolean sameBucketReplacement = !connectionChanged && activeSetChanged
                && !ScriptPackRegistry.get().serverCachePacks().isEmpty()
                && activePackDirectories().equals(hashes.keySet().stream()
                        .map(SyncedPack::encodeSyncId).collect(Collectors.toSet()));
        pendingRollbackState = sameBucketReplacement ? previousState : null;
        if (!ScriptPackRegistry.get().serverCachePacks().isEmpty()
                && (hashes.isEmpty() || activeSetChanged && !sameBucketReplacement)) {
            // Revoke the previous packs and credentials before waiting for a different set.
            Outcome outcome = deactivateAndReload("server pack hash list changed", previousState, runtimeRoot, true);
            if (outcome.shouldDisconnect()) {
                restoreConnectionState(previousState);
                return outcome;
            }
            pendingRollbackState = null;
        }
        return Outcome.accepted();
    }

    /// Bit i requests the i-th pack from the current hash list. Only the optional cache query
    /// enables partial delivery. A legacy bundle must still supply every advertised pack.
    public static synchronized long cacheMissMask() {
        pendingCacheHits = Set.of();
        if (clientModeOff() || clientModeHashOnly() || activeBucket == null || expectedHashes.isEmpty()) return 0;
        if (expectedHashes.size() > Long.SIZE || !PackSyncTrustStore.get().isServerTrusted(activeBucket)) return -1L;
        Map<String, ServerPackCache.CachedPack> cached = readCacheHits(expectedHashes.keySet());
        pendingCacheHits = Set.copyOf(cached.keySet());
        long missing = 0;
        int position = 0;
        for (String id : expectedHashes.keySet()) {
            if (!pendingCacheHits.contains(id)) missing |= 1L << position;
            position++;
        }
        return missing;
    }

    private static Map<String, ServerPackCache.CachedPack> readCacheHits(Set<String> candidates) {
        if (candidates.isEmpty()) return Map.of();
        Path bucket = ServerPackCache.bucketDir(activeBucket);
        Map<String, ServerPackCache.CachedPack> hits = new LinkedHashMap<>();
        long remaining = MAX_TOTAL_BUNDLE_BYTES;
        for (String id : candidates) {
            var pack = ServerPackCache.loadForReuse(bucket, id, expectedHashes.get(id), remaining);
            if (pack == null) continue;
            for (PackContentFile file : pack.files()) remaining -= file.bytes().length;
            hits.put(id, pack);
        }
        return hits;
    }

    /* ================= bundle ================= */

    /// Checks and activates an expected bundle on the main thread. The replacement commits only
    /// after authorization and client script reload succeed.
    public static synchronized Outcome handleBundle(NekoRuntimeRoot runtimeRoot, List<SyncedPack> packs) {
        Set<String> hits = pendingCacheHits;
        pendingCacheHits = Set.of();
        if (clientModeOff() || clientModeHashOnly()) return handleDisconnect(runtimeRoot);
        if (activeBucket == null || activeAddress == null) {
            return Outcome.disconnect("NekoJS remote script pack rejected: missing server hash list");
        }

        ActiveState previousState = pendingRollbackState != null ? pendingRollbackState : activeState();
        // Rescan after the round trip. A changed cache cannot substitute for a missing download.
        var cachedPacks = readCacheHits(hits);
        if (!hits.isEmpty()) {
            if (cachedPacks.size() != hits.size() || packs.stream().anyMatch(pack -> hits.contains(pack.syncId()))) {
                restoreConnectionState(previousState);
                return Outcome.disconnect("[NEKO-3017] NekoJS remote script pack cache changed during synchronization");
            }
            var merged = new ArrayList<>(packs);
            cachedPacks.forEach((id, cached) -> merged.add(SyncedPack.of(id,
                    id.startsWith("worldpacks:") ? "WORLD" : "GLOBAL", cached.hash(), cached.manifestJson(), cached.files())));
            packs = merged;
        }
        String reject = validateBounds(packs);
        if (reject != null) {
            restoreConnectionState(previousState);
            return Outcome.disconnect(reject);
        }
        PackSyncTrustStore trustStore = PackSyncTrustStore.get();
        var serverKeys = trustStore.forServer(activeAddress);
        byte[] trustStoreSnapshot;
        try {
            trustStoreSnapshot = trustStore.snapshotBytes();
        } catch (IOException failure) {
            restoreConnectionState(previousState);
            return Outcome.disconnect("NekoJS remote script pack rejected: trust state snapshot failed");
        }
        Path bucketDir = ServerPackCache.bucketDir(activeBucket);
        Path stagingRoot = null;
        ServerPackCache.PhysicalReplacement replacement = null;
        boolean rolledBack = false;
        boolean committed = false;
        boolean clientReloadSucceeded = false;

        try {
            // Reject malformed manifests before the activation scan can skip them. Check Ed25519
            // signatures, existing key pins and the unsigned-pack policy before staging.
            for (SyncedPack pack : packs) {
                if (!expectedHashes.containsKey(pack.syncId())) {
                    NekoJS.LOGGER.warn("Ignoring unexpected server pack {}", pack.syncId());
                    continue;
                }
                if (!isJsonObjectManifest(pack.manifestJson())) {
                    restoreConnectionState(previousState);
                    return Outcome.disconnect("NekoJS remote script pack rejected (" + pack.syncId()
                        + "): manifest is not a JSON object");
                }
                PackSignatureVerifier.Result result = PackSignatureVerifier.verify(
                    pack.syncId(), pack.scopeName(), pack.manifestJson(), pack.files(),
                    allowUnsigned(), serverKeys);
                if (!result.valid()) {
                    restoreConnectionState(previousState);
                    return Outcome.disconnect("NekoJS remote script pack rejected (" + pack.syncId()
                        + "): " + result.reason());
                }
            }

            // Stage within the bucket so write and hash failures leave the active directory intact.
            stagingRoot = ServerPackCache.createStagingRoot(bucketDir);
            for (SyncedPack pack : packs) {
                if (!expectedHashes.containsKey(pack.syncId()) || hits.contains(pack.syncId())) continue;
                ServerPackCache.stagePack(stagingRoot, pack.syncId(), pack.manifestJson(), pack.files());
            }

            // Every expected pack must exist on disk and match its expected hash.
            Map<String, ServerPackCache.CachedPack> resolved = new LinkedHashMap<>();
            for (Map.Entry<String, String> expected : expectedHashes.entrySet()) {
                boolean reused = hits.contains(expected.getKey());
                ServerPackCache.CachedPack cached = reused ? cachedPacks.get(expected.getKey())
                        : ServerPackCache.loadPack(stagingRoot, expected.getKey());
                if (cached == null) {
                    restoreConnectionState(previousState);
                    return Outcome.disconnect("NekoJS remote script pack integrity check failed: "
                        + expected.getKey() + " missing from staged cache");
                }
                if (!expected.getValue().equals(cached.hash())) {
                    restoreConnectionState(previousState);
                    return Outcome.disconnect("NekoJS remote script pack integrity check failed: "
                        + expected.getKey() + " hash mismatch after write");
                }
                var manifest = JsonParser.parseString(cached.manifestJson()).getAsJsonObject();
                var descriptor = ScriptPackManifest.parse(
                        manifest, expected.getKey()).descriptor();
                if (descriptor != null) {
                    String id = manifest.get("id").getAsString();
                    if (!expected.getKey().equals("packs:" + id) && !expected.getKey().equals("worldpacks:" + id)) {
                        throw new IllegalArgumentException("[NEKO-1016] Versioned remote package identity differs from its sync identity: " + expected.getKey());
                    }
                    descriptor.validateFiles((reused ? bucketDir : stagingRoot).resolve(SyncedPack.encodeSyncId(expected.getKey())),
                            ScriptFilePolicy.legacyRuntime());
                }
                resolved.put(expected.getKey(), cached);
            }

            if (resolved.isEmpty()) {
                // A bundle arrived with an empty expected list (every pack unexpected): log it, do not disconnect
                NekoJS.LOGGER.warn("Server pack bundle contained no expected packs; nothing to activate");
                return Outcome.accepted();
            }

            // Require server trust and signing key evidence before replacing active files.
            if (!trustStore.isServerTrusted(activeBucket)) {
                restoreConnectionState(previousState);
                return Outcome.disconnect(untrustedMessage(activeAddress));
            }
            if (runtimeRoot == null) {
                restoreConnectionState(previousState);
                return Outcome.disconnect("NekoJS remote script pack rejected: runtime trust owner is unavailable");
            }
            if (remoteSources(stagingRoot, resolved) == null) {
                restoreConnectionState(previousState);
                return Outcome.disconnect("NekoJS remote script pack rejected: explicit signing key evidence is required");
            }

            Path remoteRoot = bucketDir;
            Path previousActiveRoot = previousState.activeRoot();

            // Retain the old files until the replacement commits after a successful reload.
            replacement = ServerPackCache.replaceStaged(stagingRoot, bucketDir,
                    resolved.keySet().stream().filter(id -> !hits.contains(id)).toList());
            List<NekoTrustContext.RemoteSource> currentSources = remoteSources(bucketDir, resolved);
            if (currentSources == null) {
                RollbackOutcome rollback = rollbackBundle(runtimeRoot, remoteRoot, replacement, trustStore, trustStoreSnapshot,
                        previousState);
                rolledBack = true;
                return Outcome.disconnect(rollback.decorate(
                        "NekoJS remote script pack rejected: explicit signing key evidence is required"));
            }

            // On failure, restore files before rebuilding the previous registry and credentials from them.
            try {
                if (previousActiveRoot == null || !previousActiveRoot.equals(remoteRoot)) runtimeRoot.revokeRemoteSources(remoteRoot);
            } catch (Exception failure) {
                RollbackOutcome rollback = rollbackBundle(runtimeRoot, remoteRoot, replacement, trustStore, trustStoreSnapshot,
                        previousState);
                rolledBack = true;
                return Outcome.disconnect(rollback.decorate(
                        "NekoJS remote script pack rejected: runtime trust reset failed"));
            }
            ScriptPackRegistry.get().activateServerCachePacks(bucketDir, resolved.keySet());
            Map<String, String> scopeNames = new LinkedHashMap<>();
            for (SyncedPack pack : packs) scopeNames.put(pack.syncId(), pack.scopeName());
            for (Map.Entry<String, ServerPackCache.CachedPack> entry : resolved.entrySet()) {
                pinSigningKey(serverKeys, entry.getKey(), scopeNames.get(entry.getKey()), entry.getValue());
            }
            try {
                runtimeRoot.authorizeRemoteSources(currentSources, remoteRoot);
            } catch (Exception failure) {
                RollbackOutcome rollback = rollbackBundle(runtimeRoot, remoteRoot, replacement, trustStore, trustStoreSnapshot,
                        previousState);
                rolledBack = true;
                return Outcome.disconnect(rollback.decorate(
                        "NekoJS remote script pack rejected: runtime authorization failed"));
            }
            if (!reloadClientScripts("server pack bundle applied", true)) {
                RollbackOutcome rollback = rollbackBundle(runtimeRoot, remoteRoot, replacement, trustStore, trustStoreSnapshot,
                        previousState);
                rolledBack = true;
                return Outcome.disconnect(rollback.decorate(
                        "NekoJS remote script pack rejected: CLIENT script reload failed"));
            }
            clientReloadSucceeded = true;
            replacement.commit();
            committed = true;
            pendingRollbackState = null;
            NekoJS.LOGGER.info("Activated {} remote script pack(s) from server {}", resolved.size(), activeAddress);
            return Outcome.accepted();
        } catch (Throwable failure) {
            ServerPackCache.PhysicalReplacement failedReplacement = replacement;
            if (failedReplacement == null && failure instanceof ServerPackCache.ReplacementFailure replacementFailure) {
                failedReplacement = replacementFailure.replacement();
                replacement = failedReplacement;
            }
            if (failedReplacement != null && !rolledBack && !committed) {
                RollbackOutcome rollback = rollbackBundle(runtimeRoot, bucketDir, failedReplacement,
                        trustStore, trustStoreSnapshot, previousState, clientReloadSucceeded);
                rolledBack = true;
                return Outcome.disconnect(rollback.decorate(
                        "NekoJS remote script pack rejected: " + failure.getMessage()));
            } else {
                restoreConnectionState(previousState);
            }
            return Outcome.disconnect("NekoJS remote script pack rejected: " + failure.getMessage());
        } finally {
            if (!committed && !rolledBack && stagingRoot != null) {
                ServerPackCache.deleteRecursively(stagingRoot);
            }
        }
    }

    /* ================= Disconnect ================= */

    /// Ending a session is irreversible. A broken local script may prevent a clean reload,
    /// but it must never reactivate the previous server's packs or credentials.
    public static synchronized Outcome handleDisconnect(NekoRuntimeRoot runtimeRoot) {
        pendingCacheHits = Set.of();
        ActiveState previousState = activeState();
        pendingRollbackState = null;
        expectedHashes = Map.of();
        activeAddress = null;
        activeBucket = null;
        return deactivateAndReload("disconnected from server", previousState, runtimeRoot, false);
    }

    /* ================= Internals ================= */

    private static Outcome deactivateAndReload(String reason, ActiveState previousState,
                                               NekoRuntimeRoot runtimeRoot, boolean allowRollback) {
        var removed = ScriptPackRegistry.get().deactivateServerCachePacks();
        Path remoteRoot = previousState.remoteRoot();
        if (runtimeRoot != null) {
            try {
                try {
                    runtimeRoot.revokeRemoteSources(remoteRoot);
                } finally {
                    if (!allowRollback && !removed.isEmpty()) {
                        var manager = runtimeRoot.scriptManagerOrNull(ScriptType.CLIENT);
                        if (manager != null) manager.clearRemotePackListeners(removed);
                    }
                }
            } catch (Throwable failure) {
                if (allowRollback) restorePreviousActivation(runtimeRoot, remoteRoot, previousState);
                NekoJS.LOGGER.error("Server pack cleanup failed ({})", reason, failure);
                return Outcome.disconnect("NekoJS remote script pack deactivation failed: " + failure.getMessage());
            }
        }
        if (!removed.isEmpty()) {
            NekoJS.LOGGER.info("Deactivated {} server cache pack(s): {}", removed.size(), reason);
            if (!reloadClientScripts(reason, allowRollback || hasActiveClientRuntime(runtimeRoot))) {
                NekoJS.LOGGER.error("CLIENT runtime did not accept server pack deactivation ({})", reason);
                if (allowRollback) restorePreviousActivation(runtimeRoot, remoteRoot, previousState);
                return Outcome.disconnect("NekoJS remote script pack deactivation rejected: CLIENT script reload failed");
            }
        }
        return Outcome.accepted();
    }

    private static ActiveState activeState() {
        List<ScriptPack> active = List.copyOf(ScriptPackRegistry.get().serverCachePacks());
        Path activeRoot = active.isEmpty() ? null : active.get(0).root().getParent();
        return new ActiveState(activeAddress, activeBucket, expectedHashes, active, activeRoot,
                activeRemoteRoot());
    }

    private static void restoreConnectionState(ActiveState state) {
        pendingRollbackState = null;
        activeAddress = state.address();
        activeBucket = state.bucket();
        expectedHashes = state.expectedHashes();
    }

    /** Keep the old active generation and its trust set when a replacement reload is rejected. */
    private static boolean restorePreviousActivation(NekoRuntimeRoot runtimeRoot, Path failedRoot,
                                                     ActiveState previousState) {
        List<ScriptPack> previous = previousState.activePacks();
        if (previous.isEmpty()) {
            ScriptPackRegistry.get().deactivateServerCachePacks();
            if (runtimeRoot != null) {
                try {
                    runtimeRoot.revokeRemoteSources(failedRoot);
                } catch (Throwable failure) {
                    NekoJS.LOGGER.error("Failed to revoke remote sources while restoring an empty pack set", failure);
                    return false;
                }
            }
            return true;
        }
        Path root = previousState.activeRoot();
        List<String> syncIds = previous.stream().map(PackSyncClient::syncIdOf).toList();
        try {
            ScriptPackRegistry.get().activateServerCachePacks(root, syncIds);
        } catch (Throwable failure) {
            NekoJS.LOGGER.error("Failed to restore the previous server pack registry", failure);
            return false;
        }
        if (runtimeRoot == null) return true;
        List<NekoTrustContext.RemoteSource> sources = remoteSources(previous);
        if (sources == null) {
            NekoJS.LOGGER.error("Failed to reconstruct the previous server pack trust set after CLIENT reload failure");
            return false;
        }
        try {
            runtimeRoot.authorizeRemoteSources(sources, root);
        } catch (Exception failure) {
            NekoJS.LOGGER.error("Failed to restore the previous server pack trust set after CLIENT reload failure", failure);
            return false;
        }
        return true;
    }

    /**
     * Roll back a bundle transaction in dependency order: physical files first, then registry
     * and runtime credentials, and finally the persisted key-pin changes and connection state.
     */
    private static RollbackOutcome rollbackBundle(NekoRuntimeRoot runtimeRoot, Path failedRoot,
                                                  ServerPackCache.PhysicalReplacement replacement,
                                                  PackSyncTrustStore trustStore, byte[] trustStoreSnapshot,
                                                  ActiveState previousState) {
        return rollbackBundle(runtimeRoot, failedRoot, replacement, trustStore, trustStoreSnapshot,
                previousState, false);
    }

    /**
     * Roll back physical/logical state and, when the new client generation was already exposed,
     * reload the restored old files before reporting failure. A failed compensation is fatal:
     * reporting a normal rollback in that state would leave the client executing a generation
     * that no longer matches the physical cache.
     */
    private static RollbackOutcome rollbackBundle(NekoRuntimeRoot runtimeRoot, Path failedRoot,
                                                  ServerPackCache.PhysicalReplacement replacement,
                                                  PackSyncTrustStore trustStore, byte[] trustStoreSnapshot,
                                                  ActiveState previousState,
                                                  boolean compensateClientReload) {
        try {
            replacement.restore();
        } catch (IOException failure) {
            NekoJS.LOGGER.error("Failed to restore previous server pack files after replacement failure", failure);
            return failClosedAfterRollbackFailure(runtimeRoot, failedRoot, trustStore, trustStoreSnapshot,
                    "physical server pack restore failed: " + failure.getMessage());
        }
        try {
            if (!restorePreviousActivation(runtimeRoot, failedRoot, previousState)) {
                return failClosedAfterRollbackFailure(runtimeRoot, failedRoot, trustStore, trustStoreSnapshot,
                        "logical server pack restore failed");
            }
        } catch (Throwable failure) {
            NekoJS.LOGGER.error("Failed to restore previous server pack activation after replacement failure", failure);
            return failClosedAfterRollbackFailure(runtimeRoot, failedRoot, trustStore, trustStoreSnapshot,
                    "logical server pack restore failed: " + failure.getMessage());
        }
        if (compensateClientReload && !reloadClientScripts("compensating reload of previous server pack generation", true)) {
            return failClosedAfterRollbackFailure(runtimeRoot, failedRoot, trustStore, trustStoreSnapshot,
                    "compensating CLIENT reload failed");
        }
        try {
            trustStore.restoreBytes(trustStoreSnapshot);
        } catch (IOException failure) {
            NekoJS.LOGGER.error("Failed to restore pack sync trust state after replacement failure", failure);
            return failClosedAfterRollbackFailure(runtimeRoot, failedRoot, trustStore, trustStoreSnapshot,
                    "trust state restore failed: " + failure.getMessage());
        }
        restoreConnectionState(previousState);
        return RollbackOutcome.success();
    }

    /** Do not reinstall logical state against an unknown physical directory after rollback fails. */
    private static RollbackOutcome failClosedAfterRollbackFailure(NekoRuntimeRoot runtimeRoot,
                                                                   Path failedRoot,
                                                                   PackSyncTrustStore trustStore,
                                                                   byte[] trustStoreSnapshot,
                                                                   String reason) {
        ScriptPackRegistry.get().deactivateServerCachePacks();
        try {
            if (runtimeRoot != null) runtimeRoot.revokeRemoteSources(failedRoot);
        } catch (Throwable failure) {
            NekoJS.LOGGER.error("Failed to revoke remote sources after fatal pack rollback failure", failure);
        }
        try {
            trustStore.restoreBytes(trustStoreSnapshot);
        } catch (IOException failure) {
            NekoJS.LOGGER.error("Failed to restore pack sync trust state after fatal rollback failure", failure);
            reason += "; trust state restore failed: " + failure.getMessage();
        }
        activeAddress = null;
        activeBucket = null;
        expectedHashes = Map.of();
        pendingRollbackState = null;
        return RollbackOutcome.fatal(reason);
    }

    private static String syncIdOf(ScriptPack pack) {
        String encoded = pack.root().getFileName().toString();
        int separator = encoded.indexOf('_');
        return separator > 0
                ? encoded.substring(0, separator) + ":" + encoded.substring(separator + 1)
                : encoded;
    }

    private static Set<String> activePackDirectories() {
        Set<String> directories = new HashSet<>();
        for (ScriptPack pack : ScriptPackRegistry.get().serverCachePacks()) {
            Path root = pack.root();
            if (root != null && root.getFileName() != null) {
                directories.add(root.getFileName().toString());
            }
        }
        return directories;
    }

    private static List<NekoTrustContext.RemoteSource> remoteSources(List<ScriptPack> packs) {
        List<NekoTrustContext.RemoteSource> sources = new ArrayList<>();
        for (ScriptPack pack : packs) {
            JsonObject signature = pack.manifest() == null ? null : pack.manifest().signature();
            String keyId = signature == null ? null : PackSignatureVerifier.string(signature, "keyId");
            if ((keyId == null || keyId.isBlank()) && !allowUnsigned()) {
                return null;
            }
            try (var files = Files.walk(pack.root())) {
                files.filter(Files::isRegularFile)
                        .filter(file -> !file.getFileName().toString().equals("manifest.json"))
                        .forEach(file -> sources.add(keyId == null || keyId.isBlank()
                                ? NekoTrustContext.RemoteSource.unsigned(file, syncIdOf(pack))
                                : new NekoTrustContext.RemoteSource(file, syncIdOf(pack), keyId)));
            } catch (IOException failure) {
                return null;
            }
        }
        return List.copyOf(sources);
    }

    private static boolean reloadClientScripts(String reason, boolean required) {
        BooleanSupplier hook = clientReloadHook;
        if (hook == null) {
            if (!required) {
                NekoJS.LOGGER.debug("No client reload hook installed; no active runtime requires reload ({})", reason);
                return true;
            }
            NekoJS.LOGGER.error("No client reload hook installed; rejecting CLIENT reload ({})", reason);
            return false;
        }
        try {
            return hook.getAsBoolean();
        } catch (Throwable e) {
            NekoJS.LOGGER.error("CLIENT script reload after pack sync failed", e);
            return false;
        }
    }

    private static boolean hasActiveClientRuntime(NekoRuntimeRoot runtimeRoot) {
        return runtimeRoot != null
                && runtimeRoot.scriptManagerOrNull(ScriptType.CLIENT) != null;
    }

    private static Path activeRemoteRoot() {
        return activeBucket == null ? null : ServerPackCache.bucketDir(activeBucket);
    }

    private static void pinSigningKey(
        PackSyncTrustStore.ServerKeys serverKeys, String syncId, String scopeName, ServerPackCache.CachedPack cached
    ) {
        JsonObject signature = PackSignatureVerifier.parseSignatureBlock(cached.manifestJson());
        if (signature == null) return;
        String keyId = PackSignatureVerifier.string(signature, "keyId");
        String publicKey = PackSignatureVerifier.string(signature, "publicKey");
        if (keyId == null || publicKey == null || scopeName == null) return;
        PackSignatureVerifier.Result verified = PackSignatureVerifier.verify(
            syncId, scopeName, cached.manifestJson(), cached.files(), true, serverKeys);
        if (!verified.valid() || verified.fingerprint() == null) {
            throw new IllegalStateException("[NEKO-1017] Signing key admission failed after cache validation; pack="
                    + syncId + "; reason=" + verified.reason());
        }
        if (!serverKeys.pin(keyId, publicKey, verified.fingerprint())) {
            throw new IllegalStateException("[NEKO-1017] Signing key persistence failed; pack=" + syncId + "; key=" + keyId);
        }
    }

    private static List<NekoTrustContext.RemoteSource> remoteSources(
            Path bucketDir, Map<String, ServerPackCache.CachedPack> resolved) {
        List<NekoTrustContext.RemoteSource> sources = new ArrayList<>();
        for (Map.Entry<String, ServerPackCache.CachedPack> entry : resolved.entrySet()) {
            JsonObject signature = PackSignatureVerifier.parseSignatureBlock(entry.getValue().manifestJson());
            String keyId = signature == null ? null : PackSignatureVerifier.string(signature, "keyId");
            if ((keyId == null || keyId.isBlank()) && !allowUnsigned() && !entry.getValue().files().isEmpty()) return null;
            Path packDir = bucketDir.resolve(SyncedPack.encodeSyncId(entry.getKey()));
            for (PackContentFile file : entry.getValue().files()) {
                Path materialized = ServerPackCache.resolveInside(packDir, file.relativePath());
                if (materialized != null) {
                    sources.add(keyId == null || keyId.isBlank()
                            ? NekoTrustContext.RemoteSource.unsigned(materialized, entry.getKey())
                            : new NekoTrustContext.RemoteSource(materialized, entry.getKey(), keyId));
                }
            }
        }
        return Collections.unmodifiableList(sources);
    }

    private static String validateBounds(List<SyncedPack> packs) {
        if (packs.size() > MAX_PACKS_PER_BUNDLE) {
            return "NekoJS remote script bundle rejected: too many packs (" + packs.size() + ")";
        }
        long total = 0;
        for (SyncedPack pack : packs) {
            if (pack.manifestJson() == null
                || pack.manifestJson().getBytes(StandardCharsets.UTF_8).length > MAX_MANIFEST_BYTES) {
                return "NekoJS remote script bundle rejected: manifest too large (" + pack.syncId() + ")";
            }
            if (pack.files().size() > MAX_FILES_PER_PACK) {
                return "NekoJS remote script bundle rejected: too many files (" + pack.syncId() + ")";
            }
            for (PackContentFile file : pack.files()) {
                if (!ClientPackProjection.isClientPath(file.relativePath())) {
                    return "[NEKO-3016] Remote package contains a non-client or invalid path (" + pack.syncId() + ")";
                }
                if (file.bytes().length > MAX_FILE_BYTES) {
                    return "NekoJS remote script bundle rejected: file too large ("
                        + pack.syncId() + "/" + file.relativePath() + ")";
                }
                total += file.bytes().length;
            }
        }
        if (total > MAX_TOTAL_BUNDLE_BYTES) {
            return "NekoJS remote script bundle rejected: bundle too large (" + total + " bytes)";
        }
        return null;
    }

    private static String untrustedMessage(String address) {
        return "NekoJS: this server distributes script packs (" + address + ").\n"
            + "If you trust this server, run /nekojs trust " + address + " in a singleplayer world and reconnect.";
    }

    /// Both loader bridges use the connected endpoint during configuration, before
    /// Minecraft has a current server. A missing endpoint cannot share a trust identity.
    public static String normalizeRemoteAddress(SocketAddress remote) {
        if (remote instanceof InetSocketAddress isa) {
            String host = isa.getHostString();
            if (host != null && !host.isBlank()) {
                if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
                try {
                    return PackSyncTrustStore.endpoint(host, isa.getPort());
                } catch (IllegalArgumentException invalid) {
                    return null;
                }
            }
        }
        return null;
    }

    /** Manifest validity: parses as a JSON object (the same floor as local packs in {@code ScriptPackManifest.load}). */
    private static boolean isJsonObjectManifest(String manifestJson) {
        try {
            return JsonParser.parseString(manifestJson).isJsonObject();
        } catch (Exception malformed) {
            return false;
        }
    }

    private static boolean clientModeOff() {
        return !ClassFilter.INSTANCE.config().packSyncEnabled();
    }

    private static boolean clientModeHashOnly() {
        return SandboxConfig.PACK_SYNC_HASH_ONLY.equalsIgnoreCase(ClassFilter.INSTANCE.config().packSyncMode());
    }

    private static boolean allowUnsigned() {
        return ClassFilter.INSTANCE.config().packSyncAllowUnsigned();
    }

    /** One hash-list entry; platform payloads map to this type in common. */
    public record HashEntry(String syncId, String hash) {}

    private record ActiveState(String address, String bucket, Map<String, String> expectedHashes,
                               List<ScriptPack> activePacks, Path activeRoot, Path remoteRoot) {
        private ActiveState {
            expectedHashes = Map.copyOf(expectedHashes);
            activePacks = List.copyOf(activePacks);
        }
    }

    private record RollbackOutcome(boolean restored, String fatalReason) {
        static RollbackOutcome success() {
            return new RollbackOutcome(true, null);
        }

        static RollbackOutcome fatal(String reason) {
            return new RollbackOutcome(false, reason);
        }

        String decorate(String baseMessage) {
            return fatalReason == null ? baseMessage : baseMessage + "; fatal rollback: " + fatalReason;
        }
    }

    /** Result of handling a bundle. When disconnect is non-null the platform disconnects and shows
     * the message. */
    public record Outcome(String disconnect) {

        static Outcome accepted() {
            return new Outcome(null);
        }

        static Outcome disconnect(String message) {
            return new Outcome(message);
        }

        public boolean shouldDisconnect() {
            return disconnect != null;
        }
    }
}
