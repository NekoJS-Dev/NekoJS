package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.NekoJS;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/// Syncs probe output in place because editor locks can cause [AccessDeniedException]
/// on Windows when replacing the directory.
/// Writes are not atomic: a failure can leave a partial file or a mix of old and new files.
/// Failed deletions of stale files and legacy directories are reported as warnings.
///
/// Internal to the built-in backends, not a stable plugin extension point.
public final class ProbeOutputCommitter {

    private static final int WRITE_ATTEMPTS = 4;
    private static final long WRITE_RETRY_DELAY_MS = 75L;

    private ProbeOutputCommitter() {
    }

    /** Statistics for an in-place sync. */
    public record CommitReport(int written, int unchanged, int deleted, List<String> warnings) {
        public CommitReport {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    /**
     * Validates the keys of the rendered artifacts and returns the first illegal relative path, or
     * null when all are legal. A key is illegal when it is null or blank, is absolute, contains a
     * {@code ..} segment, or contains an illegal path character such as NUL. A backend must not
     * have arbitrary filesystem write access, so paths outside the output directory are rejected
     * here.
     */
    public static String firstIllegalRelativePath(Iterable<String> keys) {
        for (String key : keys) {
            if (key == null || key.isBlank()) return String.valueOf(key);
            Path p;
            try {
                p = Path.of(key);
            } catch (RuntimeException e) {
                return key;
            }
            if (p.isAbsolute()) return key;
            for (Path seg : p) {
                if ("..".equals(seg.toString())) return key;
            }
        }
        return null;
    }

    /**
     * Syncs the render result into {@code outputDir} in place: writes files whose content changed,
     * skips identical ones and deletes old files this run no longer produces.
     *
     * @throws IOException a file still cannot be written after retries; the message names that file
     */
    public static CommitReport commitInPlace(Path outputDir, Map<String, String> files) throws IOException {
        Path root = outputDir.toAbsolutePath().normalize();
        Files.createDirectories(root);

        Set<Path> existing = listFiles(root);
        Set<Path> keep = new HashSet<>();
        int written = 0;
        int unchanged = 0;

        for (Map.Entry<String, String> entry : files.entrySet()) {
            Path file = root.resolve(entry.getKey()).normalize();
            if (!file.startsWith(root)) {
                throw new IOException("Probe output path escapes the output directory: " + entry.getKey());
            }
            keep.add(file);
            byte[] content = entry.getValue().getBytes(StandardCharsets.UTF_8);
            if (hasSameContent(file, content)) {
                unchanged++;
                continue;
            }
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            writeWithRetry(file, content);
            written++;
        }

        List<String> warnings = new ArrayList<>();
        int deleted = 0;
        Set<String> undeletable = new TreeSet<>();
        for (Path stale : existing) {
            if (keep.contains(stale)) continue;
            if (deleteWithRetry(stale)) {
                deleted++;
            } else {
                undeletable.add(root.relativize(stale).toString());
            }
        }
        if (!undeletable.isEmpty()) {
            warnings.add("stale probe file(s) could not be removed (locked by another process?): " + undeletable);
            NekoJS.LOGGER.warn("Probe: {} stale file(s) under {} could not be removed: {}",
                    undeletable.size(), root, undeletable);
        }
        pruneEmptyDirs(root);
        warnings.addAll(cleanupLegacyDirs(outputDir));
        return new CommitReport(written, unchanged, deleted, warnings);
    }

    /// Removes leftover `.staging` and `.old` sibling directories and returns any warnings.
    public static List<String> cleanupLegacyDirs(Path outputDir) {
        List<String> warnings = new ArrayList<>();
        for (Path legacy : legacyCleanupDirs(outputDir)) {
            if (!Files.exists(legacy)) continue;
            try {
                deleteRecursive(legacy);
                NekoJS.LOGGER.info("Probe: removed leftover directory {}", legacy);
            } catch (IOException e) {
                warnings.add("leftover directory could not be removed: " + legacy);
            }
        }
        return warnings;
    }

    static List<Path> legacyCleanupDirs(Path outputDir) {
        String name = outputDir.getFileName() == null ? "" : outputDir.getFileName().toString();
        return List.of(outputDir.resolveSibling(name + ".staging"), outputDir.resolveSibling(name + ".old"));
    }

    /** Absolute normalized paths of all regular files under the directory; empty when it does not exist. */
    private static Set<Path> listFiles(Path root) throws IOException {
        if (!Files.exists(root)) return Set.of();
        Set<Path> found = new HashSet<>();
        try (var paths = Files.walk(root)) {
            paths.filter(Files::isRegularFile).forEach(p -> found.add(p.toAbsolutePath().normalize()));
        }
        return found;
    }

    /// Missing or unreadable files count as changed.
    private static boolean hasSameContent(Path file, byte[] content) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) != content.length) return false;
            return Arrays.equals(Files.readAllBytes(file), content);
        } catch (IOException e) {
            return false;
        }
    }

    private static void writeWithRetry(Path file, byte[] content) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= WRITE_ATTEMPTS; attempt++) {
            try {
                Files.write(file, content);
                return;
            } catch (IOException e) {
                // Windows can report a mapped-file lock as IOException rather than AccessDeniedException.
                last = e;
                if (attempt == WRITE_ATTEMPTS) break;
                sleepBackoff(attempt);
            }
        }
        throw new IOException("Probe output file is locked by another process: " + file
                + " (close the editor/TypeScript language server holding it and re-run /nekojs probe)", last);
    }

    private static boolean deleteWithRetry(Path file) {
        for (int attempt = 1; attempt <= WRITE_ATTEMPTS; attempt++) {
            try {
                Files.deleteIfExists(file);
                return true;
            } catch (IOException e) {
                if (attempt == WRITE_ATTEMPTS) return false;
                sleepBackoff(attempt);
            }
        }
        return false;
    }

    private static void sleepBackoff(int attempt) {
        try {
            Thread.sleep(WRITE_RETRY_DELAY_MS * attempt);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /// Prunes empty subdirectories but keeps the output root. Individual deletions are best-effort.
    private static void pruneEmptyDirs(Path root) throws IOException {
        List<Path> dirs = new ArrayList<>();
        try (var paths = Files.walk(root)) {
            paths.filter(Files::isDirectory).filter(p -> !p.equals(root)).forEach(dirs::add);
        }
        dirs.sort(Comparator.reverseOrder());
        for (Path dir : dirs) {
            try (var children = Files.list(dir)) {
                if (children.findAny().isPresent()) continue;
            } catch (IOException e) {
                continue;
            }
            try {
                Files.deleteIfExists(dir);
            } catch (IOException ignored) {
            }
        }
    }

    /// Deletes a directory tree and reports failed deletions together in one [IOException].
    /// Close the walk stream to release directory handles on Windows.
    public static void deleteRecursive(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        List<Path> failed = new ArrayList<>();
        try (var paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException e) {
                            failed.add(p);
                        }
                    });
        }
        if (!failed.isEmpty()) {
            IOException error = new IOException("Failed to delete locked probe path(s): " + failed);
            NekoJS.LOGGER.warn("Probe: failed to delete {} path(s) under {} (locked by another process?): {}",
                    failed.size(), dir, failed, error);
            throw error;
        }
    }
}
