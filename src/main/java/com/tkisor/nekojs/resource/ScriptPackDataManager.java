package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.pack.ScriptPack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackLocationInfo;
//? if >=26.3 {
/*import net.minecraft.server.packs.PackMetadataResources;
*///?}
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.RepositorySource;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import org.jspecify.annotations.NonNull;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import com.tkisor.nekojs.core.pack.ScriptPackResourceState;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import sun.misc.Unsafe;

/**
 * Mounts {@code data/} directories of enabled script packs as synthetic server data packs
 * (port of Katton's ScriptPackDataManager to NekoJS pack model).
 *
 * <p>For each enabled {@link ScriptPack} whose root contains a {@code data/} directory a
 * synthetic {@link Pack} is supplied through a {@link RepositorySource} reflectively
 * installed into the server's {@link PackRepository} {@code sources} set. Pack ids use the
 * {@code nekojs_pack_<scope>_<packId>} prefix, are forced to {@link Pack.Position#TOP} and
 * are scrubbed back out of {@code WorldDataConfiguration} after each reload so they never
 * persist into the save. The {@code data/} directories are content-hashed: an unchanged
 * signature skips the resource reload entirely.</p>
 *
 * <p>Client {@code assets/} mounting is intentionally out of scope here.</p>
 */
public final class ScriptPackDataManager {

    private ScriptPackDataManager() {}

    private static final String PACK_ID_PREFIX = "nekojs_pack_";

    private record DataEntry(String packId, String title, Path dataDir, ScriptPackScopeName scope, String dataHash) {}

    /** Scope tag used for stable pack ids; mirrors {@link com.tkisor.nekojs.core.pack.ScriptPackScope}. */
    private enum ScriptPackScopeName {
        GLOBAL, WORLD;

        static ScriptPackScopeName of(ScriptPack pack) {
            return pack.scope() == ScriptPackScope.WORLD ? WORLD : GLOBAL;
        }
    }

    private static volatile PackRepository installedRepository;
    private static volatile List<DataEntry> activeEntries = List.of();
    private static final ScriptPackResourceState RESOURCE_STATE =
            new ScriptPackResourceState();

    private static final RepositorySource REPOSITORY_SOURCE = output -> {
        for (DataEntry entry : activeEntries) {
            Pack pack = createPack(entry);
            if (pack != null) {
                output.accept(pack);
            }
        }
    };

    /** True when at least one of the packs carries a {@code data/} directory worth mounting. */
    public static boolean hasDataPacks(List<ScriptPack> packs) {
        for (ScriptPack pack : packs) {
            if (pack.scope() != ScriptPackScope.MOD && Files.isDirectory(pack.root().resolve("data"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Installs the repository source (once per repository) and refreshes the active entry
     * list from the given packs. Returns true when a resource reload is needed (content
     * signature changed, or the repository changed while entries exist).
     */
    public static boolean activateForServer(MinecraftServer server, List<ScriptPack> packs) {
        return activateForServerChecked(server, packs).reloadRequired();
    }

    /** Separates a failed mount from an unchanged pack selection for truthful operation results. */
    public record ActivationResult(boolean success, boolean reloadRequired) {}

    public static synchronized ActivationResult activateForServerChecked(MinecraftServer server, List<ScriptPack> packs) {
        PackRepository repository = server.getPackRepository();
        if (!installRepositorySource(repository)) {
            return new ActivationResult(false, false);
        }

        List<DataEntry> entries = new ArrayList<>();
        for (ScriptPack pack : packs) {
            DataEntry entry = createEntry(pack);
            if (entry != null) {
                entries.add(entry);
            }
        }
        String nextSignature = String.join("\u001f", entries.stream()
                .map(e -> e.packId() + "\u001e" + e.dataDir() + "\u001e" + e.dataHash())
                .toList());

        activeEntries = List.copyOf(entries);
        return new ActivationResult(true, RESOURCE_STATE.select(repository, nextSignature));
    }

    /** Drops all mounted state (server stopped: the repository dies with the server). */
    public static synchronized void reset() {
        installedRepository = null;
        activeEntries = List.of();
        RESOURCE_STATE.reset();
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
            if (!installRepositorySource(repository)) {
                result.complete(false);
                return;
            }

            var revision = RESOURCE_STATE.capture(repository);
            repository.reload();
            Set<String> requestedIds = new LinkedHashSet<>(repository.getSelectedIds());
            for (DataEntry entry : activeEntries) {
                requestedIds.add(entry.packId());
            }
            repository.setSelected(requestedIds);
            List<String> selectedIds = List.copyOf(repository.getSelectedIds());

            NekoJS.LOGGER.info("Reloading server resources for {} nekojs script pack(s)", activeEntries.size());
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

    /** Removes the nekojs pack ids from worldData so they never persist into the save. */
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

    private static boolean installRepositorySource(PackRepository repository) {
        if (installedRepository == repository) {
            return true;
        }
        Set<RepositorySource> sources = readSources(repository);
        if (sources == null) {
            NekoJS.LOGGER.warn("Cannot access server data pack repository sources; script pack data not mounted");
            return false;
        }
        for (RepositorySource source : sources) {
            if (source == REPOSITORY_SOURCE) {
                installedRepository = repository;
                return true;
            }
        }
        Set<RepositorySource> updated = new LinkedHashSet<>(sources);
        updated.add(REPOSITORY_SOURCE);
        if (!writeSources(repository, updated)) {
            return false;
        }
        installedRepository = repository;
        return true;
    }

    private static DataEntry createEntry(ScriptPack pack) {
        // Content mods expose data at the JAR root through the loader's native pack.
        // Mounting their materialized script copy would duplicate resources and reload startup.
        if (pack.scope() == ScriptPackScope.MOD) return null;
        Path dataDir = pack.root().resolve("data");
        if (!Files.isDirectory(dataDir)) {
            return null;
        }
        String dataHash = hashDirectory(dataDir);
        if (dataHash == null) {
            return null;
        }
        String packId = PACK_ID_PREFIX + ScriptPackScopeName.of(pack).name().toLowerCase(Locale.ROOT)
                + "_" + sanitizePackId(pack.id());
        return new DataEntry(packId, pack.name() + " data", dataDir, ScriptPackScopeName.of(pack), dataHash);
    }

    private static Pack createPack(DataEntry entry) {
        PackLocationInfo location = new PackLocationInfo(
                entry.packId(),
                Component.literal(entry.title()),
                NekoJSPackSource.PACK_SOURCE_NEKO,
                Optional.empty());
        return Pack.readMetaAndCreate(
                location,
                new Pack.ResourcesSupplier() {
//? if >=26.3 {
/*                    @Override
                    public @NonNull PackMetadataResources openMetadata(PackLocationInfo locationInfo) {
                        return new NekoJSPathPackResources(entry.packId(), entry.dataDir().getParent(), PackType.SERVER_DATA);
                    }

                    @Override
                    public @NonNull Stream<PackResources> openResources(@NonNull PackLocationInfo locationInfo, Pack.@NonNull Metadata metadata) {
                        return Stream.of(new NekoJSPathPackResources(entry.packId(), entry.dataDir().getParent(), PackType.SERVER_DATA));
                    }
*///?} else {
                    @Override
                    public @NonNull PackResources openPrimary(PackLocationInfo locationInfo) {
                        return new NekoJSPathPackResources(entry.packId(), entry.dataDir().getParent(), PackType.SERVER_DATA);
                    }

                    @Override
                    public @NonNull PackResources openFull(@NonNull PackLocationInfo locationInfo, Pack.@NonNull Metadata metadata) {
                        return openPrimary(locationInfo);
                    }
//?}
                },
                PackType.SERVER_DATA,
                new PackSelectionConfig(true, Pack.Position.TOP, false));
    }

    private static String hashDirectory(Path dataDir) {
        try (Stream<Path> stream = Files.walk(dataDir)) {
            List<Path> files = stream.filter(Files::isRegularFile).sorted().toList();
            if (files.isEmpty()) {
                return null;
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Path file : files) {
                String relative = dataDir.relativize(file).toString().replace('\\', '/');
                digest.update(relative.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Files.readAllBytes(file));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            NekoJS.LOGGER.warn("Failed to hash script pack data directory {}", dataDir, e);
            return null;
        }
    }

    private static boolean isNekojsPackId(String id) {
        return id != null && id.startsWith(PACK_ID_PREFIX);
    }

    private static String sanitizePackId(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            out.append(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' ? c : '_');
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static Set<RepositorySource> readSources(PackRepository repository) {
        Field field = SourcesReflection.FIELD;
        if (field == null) {
            return null;
        }
        Object raw;
        try {
            raw = field.get(repository);
        } catch (Exception e) {
            raw = UnsafeSourcesFallback.get(repository);
        }
        return raw instanceof Set<?> set ? (Set<RepositorySource>) set : null;
    }

    private static boolean writeSources(PackRepository repository, Set<RepositorySource> value) {
        Field field = SourcesReflection.FIELD;
        if (field == null) {
            NekoJS.LOGGER.warn("Cannot write field 'sources' on {}", repository.getClass().getName());
            return false;
        }
        try {
            field.set(repository, value);
            return true;
        } catch (Exception e) {
            if (UnsafeSourcesFallback.put(repository, value)) {
                return true;
            }
            NekoJS.LOGGER.warn("Failed to write field 'sources' on {}", repository.getClass().getName(), e);
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Cached reflective access to PackRepository#sources. Standard
    // Field.get/set is always attempted first; sun.misc.Unsafe is loaded
    // lazily only if standard reflection fails (e.g. on a final field).
    // ------------------------------------------------------------------

    private static final class SourcesReflection {
        private static final Field FIELD = findSourcesField();

        private static Field findSourcesField() {
            for (Class<?> c = PackRepository.class; c != null; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField("sources");
                    try {
                        f.setAccessible(true);
                    } catch (Exception ignored) {
                        // Fall back to Unsafe offset access only if standard reflection fails.
                    }
                    return f;
                } catch (NoSuchFieldException ignored) {
                }
            }
            return null;
        }
    }

    private static final class UnsafeSourcesFallback {
        @SuppressWarnings("removal")
        private static final Unsafe UNSAFE = resolveUnsafe();
        @SuppressWarnings("removal")
        private static final long OFFSET = resolveOffset();

        @SuppressWarnings("removal")
        private static Unsafe resolveUnsafe() {
            try {
                Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
                unsafeField.setAccessible(true);
                return (Unsafe) unsafeField.get(null);
            } catch (Exception | LinkageError ignored) {
                return null;
            }
        }

        @SuppressWarnings("removal")
        private static long resolveOffset() {
            if (UNSAFE == null || SourcesReflection.FIELD == null) {
                return -1L;
            }
            try {
                return UNSAFE.objectFieldOffset(SourcesReflection.FIELD);
            } catch (Exception | LinkageError ignored) {
                return -1L;
            }
        }

        @SuppressWarnings("removal")
        private static Object get(Object target) {
            if (UNSAFE == null || OFFSET < 0) {
                return null;
            }
            try {
                return UNSAFE.getObject(target, OFFSET);
            } catch (Exception | LinkageError ignored) {
                return null;
            }
        }

        @SuppressWarnings("removal")
        private static boolean put(Object target, Object value) {
            if (UNSAFE == null || OFFSET < 0) {
                return false;
            }
            try {
                UNSAFE.putObject(target, OFFSET, value);
                return true;
            } catch (Exception | LinkageError ignored) {
                return false;
            }
        }
    }
}
