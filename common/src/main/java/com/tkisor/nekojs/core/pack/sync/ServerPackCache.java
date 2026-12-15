package com.tkisor.nekojs.core.pack.sync;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.pack.ScriptPackManifest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import com.tkisor.nekojs.core.pack.ScriptPackState;
import java.util.function.Consumer;

/// Caches server packs by bucket and encoded sync ID. Content paths must be relative
/// and stay inside the pack directory. Before using a cached pack, callers must rescan
/// it with [#loadPack] and compare the resulting hash with the expected hash.
public final class ServerPackCache {
    private static volatile IOException nextCommitFailureForTests;

    private ServerPackCache() {}

    /** Local tooling reuses the staged replacement and restoration used by remote activation. */
    public static Path installLocal(Path root, String id, String manifest, List<PackContentFile> files,
            boolean replace, Consumer<Path> validate) throws IOException {
        if (!id.matches("[a-z0-9][a-z0-9_-]*")) throw new IOException("[NEKO-1018] Invalid local package id");
        root = root.toAbsolutePath().normalize();
        for (Path segment : root) if (segment.toString().equals("server_packs") || segment.toString().equals("mod_packs")) {
            throw new IOException("[NEKO-1018] Local installation cannot write protected source caches");
        }
        Path target = root.resolve(id);
        if (Files.exists(target) && !replace) throw new IOException("[NEKO-1018] Package target already exists: " + target);
        if (!NekoJSPaths.isInside(target, root) || Files.isSymbolicLink(target)) throw new IOException("[NEKO-1018] Package target escapes its root");
        Path stage = createStagingRoot(root);
        PhysicalReplacement replacement = null;
        try {
            stagePack(stage, id, manifest, files);
            Path staged = stage.resolve(id);
            Path state = target.resolve(ScriptPackState.FILE_NAME);
            if (!Files.notExists(state, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(state, LinkOption.NOFOLLOW_LINKS) || !NekoJSPaths.isInside(state, target)
                        || ScriptPackState.load(target) == null) {
                    throw new IOException("[NEKO-1018] Existing package intent is unreadable; installation rejected");
                }
                Files.copy(state, staged.resolve(ScriptPackState.FILE_NAME));
            }
            validate.accept(staged);
            replacement = replaceStaged(stage, root, List.of(id));
            validate.accept(target);
            replacement.commit();
            return target;
        } catch (Throwable failure) {
            if (replacement == null && failure instanceof ReplacementFailure rf) {
                replacement = rf.replacement();
            }
            try {
                if (replacement != null) replacement.restore();
                else deleteRecursivelyStrict(stage);
            } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            if (failure instanceof IOException io) throw io;
            throw new IOException("[NEKO-1018] Local package installation failed; previous content restored when restoration succeeded", failure);
        }
    }

    /** The bucket directory {@code nekojs/server_packs/<bucket>}, created when missing. */
    public static Path bucketDir(String bucket) {
        Path dir = NekoJSPaths.get().serverPacks().resolve(bucket);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create server pack cache bucket: " + dir, e);
        }
        return dir;
    }

    /// Writes directly after attempting to remove the previous directory. I/O failures are
    /// logged, not propagated. Use staged replacement when the previous files must be recoverable.
    public static void persistPack(Path bucketDir, String syncId, String manifestJson, List<PackContentFile> files) {
        Path packDir = null;
        try {
            packDir = resolvePackDir(bucketDir, syncId);
            deleteRecursively(packDir);
            writePack(packDir, manifestJson, files);
        } catch (IOException e) {
            NekoJS.LOGGER.warn("Failed to persist server pack {} to {}: {}", syncId, packDir != null ? packDir : bucketDir, e.toString());
        }
    }

    /** Create a same-filesystem staging root for one bundle replacement. */
    static Path createStagingRoot(Path bucketDir) throws IOException {
        Files.createDirectories(bucketDir);
        return Files.createTempDirectory(bucketDir, ".nekojs-stage-");
    }

    /** Write one pack below a staging root without touching the active bucket entry. */
    static void stagePack(Path stagingRoot, String syncId, String manifestJson,
                          List<PackContentFile> files) throws IOException {
        Path packDir = resolvePackDir(stagingRoot, syncId);
        deleteRecursively(packDir);
        writePack(packDir, manifestJson, files);
    }

    /// Installs staged packs while retaining the previous directories for rollback, even
    /// when a sync ID is reused. The caller commits or restores the files after runtime reload.
    static PhysicalReplacement replaceStaged(Path stagingRoot, Path bucketDir,
                                              Collection<String> syncIds) throws IOException {
        PhysicalReplacement replacement = new PhysicalReplacement(stagingRoot, bucketDir);
        try {
            for (String syncId : syncIds) {
                replacement.replace(syncId);
            }
            return replacement;
        } catch (IOException failure) {
            try {
                replacement.restore();
            } catch (IOException cleanupFailure) {
                throw new ReplacementFailure("Failed to restore server pack files after replacement setup failure",
                        replacement, failure, cleanupFailure);
            }
            throw failure;
        }
    }

    private static Path resolvePackDir(Path root, String syncId) throws IOException {
        if (syncId == null || syncId.isBlank()) {
            throw new IOException("Invalid server pack id: " + syncId);
        }
        String encoded = SyncedPack.encodeSyncId(syncId);
        if (encoded.isEmpty() || ".".equals(encoded) || "..".equals(encoded)) {
            throw new IOException("Invalid server pack id: " + syncId);
        }
        Path normalizedRoot = root.normalize();
        Path packDir = normalizedRoot.resolve(encoded).normalize();
        if (!packDir.startsWith(normalizedRoot) || packDir.equals(normalizedRoot)) {
            throw new IOException("Invalid server pack id: " + syncId);
        }
        return packDir;
    }

    private static void writePack(Path packDir, String manifestJson, List<PackContentFile> files)
            throws IOException {
        if (manifestJson == null || files == null) {
            throw new IOException("Server pack manifest/files must not be null");
        }
        Files.createDirectories(packDir);
        Files.writeString(packDir.resolve(ScriptPackManifest.FILE_NAME), manifestJson, StandardCharsets.UTF_8);
        for (PackContentFile file : files) {
            Path target = resolveInside(packDir, file.relativePath());
            if (target == null) {
                throw new IOException("Path traversal rejected: " + file.relativePath());
            }
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.write(target, file.bytes());
        }
    }

    /** Rescans a cached pack from disk: returns the raw manifest, the content files and the
     * recomputed hash. Returns null when the directory is missing or has no manifest. */
    public static CachedPack loadPack(Path bucketDir, String syncId) {
        Path packDir = null;
        try {
            packDir = resolvePackDir(bucketDir, syncId);
            if (!Files.isDirectory(packDir)) return null;
            byte[] manifestBytes = PackHasher.readManifestBytes(packDir);
            List<PackContentFile> files = PackHasher.readContentFiles(packDir);
            String manifestJson = new String(manifestBytes, StandardCharsets.UTF_8);
            return new CachedPack(manifestJson, files, PackHasher.hash(manifestBytes, files));
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            NekoJS.LOGGER.warn("Failed to load cached server pack {}: {}", packDir != null ? packDir : syncId, e.toString());
            return null;
        }
    }

    /// An unchanged directory can stay in place only if every regular file is accounted for.
    /// A missing, oversized, unrecognized or unreadable entry is a cache miss.
    static CachedPack loadForReuse(Path bucketDir, String syncId, String expectedHash, long remainingBytes) {
        if (!syncId.matches("(packs|worldpacks):[a-z0-9_-]+") || Files.isSymbolicLink(bucketDir)) return null;
        try {
            Path root = resolvePackDir(bucketDir, syncId);
            if (!Files.isDirectory(root) || Files.isSymbolicLink(root)) return null;
            Path manifest = root.resolve(ScriptPackManifest.FILE_NAME);
            if (!Files.isRegularFile(manifest) || Files.isSymbolicLink(manifest)
                    || Files.size(manifest) > PackSyncClient.MAX_MANIFEST_BYTES) return null;
            byte[] bytes = Files.readAllBytes(manifest);
            List<PackContentFile> files = new ArrayList<>();
            try (Stream<Path> paths = Files.walk(root)) {
                var entries = paths.iterator();
                while (entries.hasNext()) {
                    Path path = entries.next();
                    if (Files.isSymbolicLink(path)) return null;
                    if (Files.isDirectory(path) || path.equals(manifest)) continue;
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    if (!Files.isRegularFile(path) || !ClientPackProjection.isClientPath(relative)
                            || files.size() >= PackSyncClient.MAX_FILES_PER_PACK
                            || Files.size(path) > Math.min(PackSyncClient.MAX_FILE_BYTES, remainingBytes)) return null;
                    byte[] content = Files.readAllBytes(path);
                    remainingBytes -= content.length;
                    if (remainingBytes < 0 || content.length > PackSyncClient.MAX_FILE_BYTES) return null;
                    files.add(new PackContentFile(relative, content));
                }
            }
            String hash = PackHasher.hash(bytes, files);
            if (!hash.equals(expectedHash)) return null;
            return new CachedPack(new String(bytes, StandardCharsets.UTF_8), files, hash);
        } catch (IOException | UncheckedIOException | IllegalArgumentException failure) {
            return null;
        }
    }

    /** Path traversal check: the normalized relative path must stay inside packDir. Returns null when
     * it does not. */
    static Path resolveInside(Path packDir, String relativePath) {
        if (relativePath == null) return null;
        Path normalized = Path.of(relativePath).normalize();
        if (normalized.isAbsolute() || normalized.startsWith("..")) return null;
        Path resolved = packDir.resolve(normalized).normalize();
        return resolved.startsWith(packDir.normalize()) ? resolved : null;
    }

    static void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) return;
        try (Stream<Path> stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Direct cache cleanup is best-effort; transactional cleanup uses strict deletion.
                }
            });
        } catch (IOException e) {
            NekoJS.LOGGER.warn("Failed to delete server pack cache dir {}: {}", dir, e.toString());
        }
    }

    /** Strict deletion used by transactional replacement; a failed delete must reach the caller. */
    static void deleteRecursivelyStrict(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) return;
        List<Path> paths;
        try (Stream<Path> stream = Files.walk(dir)) {
            paths = stream.sorted(Comparator.reverseOrder()).toList();
        }
        IOException failure = null;
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
                if (Files.exists(path)) {
                    throw new IOException("Path still exists after delete: " + path);
                }
            } catch (IOException deleteFailure) {
                if (failure == null) failure = deleteFailure;
                else failure.addSuppressed(deleteFailure);
            }
        }
        if (failure != null) throw failure;
        if (Files.exists(dir)) {
            throw new IOException("Directory still exists after delete: " + dir);
        }
    }

    /** Deterministic failure switch for the physical-commit rollback tests. */
    static void failNextCommitForTests(IOException failure) {
        nextCommitFailureForTests = failure;
    }

    /** Snapshot of a pack rescanned from disk. */
    public record CachedPack(String manifestJson, List<PackContentFile> files, String hash) {}

    static final class PhysicalReplacement {
        private final Path stagingRoot;
        private final Path bucketDir;
        private final Path backupRoot;
        private final RecursiveDelete deleteOperation;
        private final List<Entry> entries = new ArrayList<>();
        private boolean restored;

        PhysicalReplacement(Path stagingRoot, Path bucketDir) throws IOException {
            this(stagingRoot, bucketDir, ServerPackCache::deleteRecursivelyStrict);
        }

        PhysicalReplacement(Path stagingRoot, Path bucketDir, RecursiveDelete deleteOperation) throws IOException {
            this.stagingRoot = stagingRoot;
            this.bucketDir = bucketDir;
            this.backupRoot = stagingRoot.resolve(".rollback");
            this.deleteOperation = deleteOperation;
            Files.createDirectories(backupRoot);
        }

        void replace(String syncId) throws IOException {
            Path staged = resolvePackDir(stagingRoot, syncId);
            Path target = resolvePackDir(bucketDir, syncId);
            Path backup = resolvePackDir(backupRoot, syncId);
            if (!Files.isDirectory(staged)) {
                throw new IOException("Staged server pack is missing: " + syncId);
            }
            Entry entry = new Entry(target, backup, Files.exists(target));
            entries.add(entry);
            if (entry.hadOriginal()) {
                Files.createDirectories(backup.getParent());
                Files.move(target, backup);
            }
            Files.move(staged, target);
        }

        void restore() throws IOException {
            if (restored) return;
            IOException failure = null;
            for (int i = entries.size() - 1; i >= 0; i--) {
                Entry entry = entries.get(i);
                try {
                    deleteOperation.delete(entry.target());
                    if (entry.hadOriginal() && Files.exists(entry.backup())) {
                        Files.move(entry.backup(), entry.target());
                    } else if (entry.hadOriginal()) {
                        throw new IOException("Rollback backup is missing: " + entry.backup());
                    }
                } catch (IOException cleanupFailure) {
                    if (failure == null) failure = cleanupFailure;
                    else failure.addSuppressed(cleanupFailure);
                }
            }
            if (failure != null) throw failure;
            deleteOperation.delete(stagingRoot);
            restored = true;
        }

        void commit() throws IOException {
            IOException injected = nextCommitFailureForTests;
            nextCommitFailureForTests = null;
            if (injected != null) throw injected;
            deleteOperation.delete(stagingRoot);
            restored = true;
        }

        private record Entry(Path target, Path backup, boolean hadOriginal) {}
    }

    @FunctionalInterface
    interface RecursiveDelete {
        void delete(Path path) throws IOException;
    }

    static final class ReplacementFailure extends IOException {
        private final PhysicalReplacement replacement;

        ReplacementFailure(String message, PhysicalReplacement replacement,
                           IOException original, IOException cleanupFailure) {
            super(message, original);
            this.replacement = replacement;
            addSuppressed(cleanupFailure);
        }

        PhysicalReplacement replacement() {
            return replacement;
        }
    }
}
