package com.tkisor.nekojs.core.pack.sync;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.pack.PackDependencyPlan;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// Server-side pack selection shared by both loaders. Only public client content enters the wire snapshot.
public final class PackSyncServer {

    /**
     * Id of the configuration-phase push task. Every platform's {@code ConfigurationTask.Type}
     * uses the same string, so the task identity matches on NeoForge and fabric.
     */
    public static final String TASK_ID = NekoJS.MODID + ":pack_sync";

    private PackSyncServer() {}

    /** Whether packSync is enabled in the current engine.toml (mode is not off). */
    public static boolean enabled() {
        return ClassFilter.INSTANCE.config().packSyncEnabled();
    }

    /** Whether the current mode is hashOnly. Only hashes are synced, so the client never executes
     * the remote packs. */
    public static boolean hashOnly() {
        return SandboxConfig.PACK_SYNC_HASH_ONLY.equalsIgnoreCase(ClassFilter.INSTANCE.config().packSyncMode());
    }

    /// Send hashes first during configuration. Follow with a bundle only if at least one pack
    /// was collected and the mode is not `hashOnly`.
    public static boolean shouldSendBundle(int gatheredPackCount) {
        return enabled() && !hashOnly() && gatheredPackCount > 0
                && gatheredPackCount <= PackSyncClient.MAX_PACKS_PER_BUNDLE;
    }

    /// Keep disabled or private providers visible during resolution so a same-name package
    /// cannot silently replace them in the client cache. Each dependency must ship successfully.
    public static List<SyncedPack> collectSyncPacks() {
        var sources = ScriptPackRegistry.get().allPacks().stream()
                .filter(pack -> pack.scope() == ScriptPackScope.GLOBAL || pack.scope() == ScriptPackScope.WORLD)
                .toList();
        var plan = PackDependencyPlan.forDistribution(sources);
        boolean allowUnsigned = ClassFilter.INSTANCE.config().packSyncAllowUnsigned();
        Map<String, SyncedPack> snapshots = new HashMap<>();
        for (ScriptPack pack : plan.ordered()) {
            if (!pack.manifest().clientSync()) continue;
            if (!snapshots.keySet().containsAll(plan.dependencies().get(pack.selector()))) continue;
            try {
                var manifest = ClientPackProjection.readManifest(pack.root());
                if (!manifest.equals(pack.manifest().raw())) {
                    NekoJS.LOGGER.warn("[NEKO-3016] Skipped sync of {}: manifest changed since discovery, reload packs first", pack.selector());
                    continue;
                }
                var client = ClientPackProjection.read(pack.root(), manifest, pack.id());
                if (client.files().isEmpty()) continue;
                String json = client.manifest().toString();
                var signature = PackSignatureVerifier.verify(syncId(pack), pack.scope().name(),
                        json, client.files(), allowUnsigned, null);
                if (!signature.valid()) {
                    NekoJS.LOGGER.warn("[NEKO-3016] Skipped sync of {}: {}. Sign the client projection with sign-client",
                            pack.selector(), signature.reason());
                    continue;
                }
                String hash = PackHasher.hash(json.getBytes(StandardCharsets.UTF_8), client.files());
                snapshots.put(pack.selector(), new SyncedPack(syncId(pack), pack.scope().name(), hash, json, client.files()));
            } catch (Exception failure) {
                NekoJS.LOGGER.warn("[NEKO-3016] Skipped sync of {}: {}", pack.selector(), failure.toString());
            }
        }
        // Check the complete dependency closure before either loader advertises any hashes.
        int limit = hashOnly() ? PackSyncClient.MAX_HASH_ENTRIES : PackSyncClient.MAX_PACKS_PER_BUNDLE;
        if (enabled() && snapshots.size() > limit) {
            throw new IllegalStateException("[NEKO-3017] Too many script packs for synchronization: "
                    + snapshots.size() + " (maximum " + limit + ")");
        }
        // Preserve registry order for resource overrides, independent of dependency order.
        return sources.stream().map(pack -> snapshots.get(pack.selector())).filter(Objects::nonNull).toList();
    }

    /** Builds the syncId as {@code <scope idSegment>:<packId>}, for example {@code packs:demo} or
     * {@code worldpacks:demo}. */
    public static String syncId(ScriptPack pack) {
        return pack.scope().idSegment() + ":" + pack.id();
    }
}
