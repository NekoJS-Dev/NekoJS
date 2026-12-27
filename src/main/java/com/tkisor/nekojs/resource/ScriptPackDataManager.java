package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.recipe.RecipeJsonTypeCatalog;
import com.tkisor.nekojs.core.pack.PackDependencyPlan;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackResourceState;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/// Native directory pack sources own mounting on both loaders. Track changes independently
/// so a command only starts a resource reload for a new or previously failed revision.
public final class ScriptPackDataManager {
    private ScriptPackDataManager() {}

    private static final ScriptPackResourceState RESOURCE_STATE = new ScriptPackResourceState();

    public static boolean hasDataPacks(List<ScriptPack> packs) {
        return packs.stream().anyMatch(pack -> pack.enabled() && pack.scope() != ScriptPackScope.MOD
                && pack.scope() != ScriptPackScope.SERVER_CACHE && Files.isDirectory(pack.root().resolve("data")));
    }

    public static boolean activateForServer(MinecraftServer server, List<ScriptPack> packs) {
        return activateForServerChecked(server, packs).reloadRequired();
    }

    public record ActivationResult(boolean success, boolean reloadRequired) {}

    public static synchronized ActivationResult activateForServerChecked(MinecraftServer server, List<ScriptPack> packs) {
        try {
            String signature = dataSignature(ScriptPackResources.select(
                    packs, PackType.SERVER_DATA, PackDependencyPlan.Environment.current()));
            return new ActivationResult(true, RESOURCE_STATE.select(server.getPackRepository(), signature));
        } catch (IOException | RuntimeException failure) {
            NekoJS.LOGGER.warn("Failed to inspect script pack data", failure);
            return new ActivationResult(false, false);
        }
    }

    /// Acknowledge the first native pass. Fabric has already found the save's packs,
    /// while NeoForge discovers them after this call.
    public static synchronized void recordInitialSelection(MinecraftServer server, List<ScriptPack> packs) {
        if (activateForServerChecked(server, packs).success()) RESOURCE_STATE.applied(RESOURCE_STATE.capture());
    }

    static String dataSignature(List<ScriptPack> packs) throws IOException {
        if (packs.isEmpty()) return "";
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
        try (var output = new DigestOutputStream(OutputStream.nullOutputStream(), digest)) {
            for (var pack : packs) {
                Path data = pack.root().resolve("data");
                update(digest, pack.selector());
                update(digest, data.toString());
                try (var files = Files.walk(data)) {
                    for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                        update(digest, data.relativize(file).toString());
                        update(digest, Long.toString(Files.size(file)));
                        Files.copy(file, output);
                    }
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void update(MessageDigest digest, String field) {
        digest.update(field.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
    }

    public static synchronized void reset() {
        RESOURCE_STATE.reset();
        RecipeJsonTypeCatalog.setCatalog(null);
    }

    /**
     * Re-selects (and reloads) server resources with the nekojs packs included. Runs on the
     * server thread; when called from another thread the work is scheduled there instead.
     */
    public static boolean reloadServerResources(MinecraftServer server) {
        if (server.isSameThread()) {
            return reloadServerResourcesOnServerThread(server);
        }
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        server.execute(() -> result.complete(reloadServerResourcesOnServerThread(server)));
        try {
            return result.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            NekoJS.LOGGER.warn("Failed to reload server resources for script pack data", e);
            return false;
        }
    }

    private static boolean reloadServerResourcesOnServerThread(MinecraftServer server) {
        try {
            CompletableFuture<Boolean> future = reloadServerResourcesAsync(server, () -> true);
            waitForReload(server, future);
            return future.join();
        } catch (Exception e) {
            NekoJS.LOGGER.warn("Failed to mount nekojs script pack data", e);
            return false;
        }
    }

    /** Completes after resources and world metadata, without blocking the server owner thread. */
    public static CompletableFuture<Boolean> reloadServerResourcesAsync(
            MinecraftServer server, BooleanSupplier stillCurrent) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        Runnable start = () -> startResourceReload(server, stillCurrent, result);
        try {
            if (server.isSameThread()) start.run();
            else server.execute(start);
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
        return result;
    }

    private static void startResourceReload(MinecraftServer server, BooleanSupplier stillCurrent,
                                            CompletableFuture<Boolean> result) {
        try {
            if (!stillCurrent.getAsBoolean()) { result.complete(false); return; }
            PackRepository repository = server.getPackRepository();
            var revision = RESOURCE_STATE.capture(repository);
            repository.reload();
            List<String> selectedIds = List.copyOf(repository.getSelectedIds());
            server.reloadResources(selectedIds).whenComplete((ignored, failure) -> {
                if (failure != null) { result.completeExceptionally(failure); return; }
                Runnable finish = () -> {
                    try {
                        if (!stillCurrent.getAsBoolean()) { result.complete(false); return; }
                        restoreWorldDataConfiguration(server);
                        result.complete(RESOURCE_STATE.applied(revision));
                    } catch (RuntimeException finishFailure) {
                        result.completeExceptionally(finishFailure);
                    }
                };
                try {
                    if (server.isSameThread()) finish.run();
                    else server.execute(finish);
                } catch (RuntimeException dispatchFailure) {
                    result.completeExceptionally(dispatchFailure);
                }
            });
        } catch (Exception failure) {
            result.completeExceptionally(failure);
        }
    }

    /// Removes synthetic IDs from both enabled and disabled pack lists.
    private static void restoreWorldDataConfiguration(MinecraftServer server) {
        WorldDataConfiguration current = server.getWorldData().getDataConfiguration();
        DataPackConfig packs = current.dataPacks();
        List<String> enabled = packs.getEnabled().stream().filter(id -> !isNekojsPackId(id)).toList();
        List<String> disabled = packs.getDisabled().stream().filter(id -> !isNekojsPackId(id)).toList();
        if (enabled.size() == packs.getEnabled().size() && disabled.size() == packs.getDisabled().size()) {
            return;
        }
        server.getWorldData().setDataConfiguration(
                new WorldDataConfiguration(new DataPackConfig(enabled, disabled), current.enabledFeatures()));
    }

    private static void waitForReload(MinecraftServer server, CompletableFuture<?> future) {
        if (server.isSameThread()) {
            server.managedBlock((BooleanSupplier) future::isDone);
            future.join();
        } else {
            try {
                future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                NekoJS.LOGGER.warn("Script pack data resource reload failed", e);
            }
        }
    }

    /// Discard legacy standalone IDs written before script packs became native layers.
    private static boolean isNekojsPackId(String id) {
        return id != null && id.startsWith("nekojs_pack_");
    }
}
