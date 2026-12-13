package com.tkisor.nekojs.probe;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/// `regenerateGoldens` sets `nekojs.golden.regenerate=true` to overwrite the
/// source fixtures and skip the corresponding golden comparisons.
final class ProbeGoldenSupport {
    private ProbeGoldenSupport() {}

    /** Whether golden regeneration mode is active. */
    static boolean regenerateEnabled() {
        return Boolean.getBoolean("nekojs.golden.regenerate");
    }

    /// Normal tests read Gradle's `build/resources/test` copy. Regeneration redirects
    /// that path to `src/test/resources`, leaving other file layouts unchanged.
    /// Returns `null` for missing, invalid, or non-file resources.
    static Path resourceDir(Class<?> owner, String basePath) {
        var url = owner.getResource(basePath);
        if (url == null || !"file".equals(url.getProtocol())) return null;
        final Path resolved;
        try {
            resolved = Path.of(url.toURI());
        } catch (URISyntaxException e) {
            return null;
        }
        if (!regenerateEnabled()) {
            return resolved;
        }
        for (int i = 0; i + 3 < resolved.getNameCount(); i++) {
            if ("build".equals(resolved.getName(i).toString())
                    && "resources".equals(resolved.getName(i + 1).toString())
                    && "test".equals(resolved.getName(i + 2).toString())) {
                Path moduleDir = resolved.subpath(0, i);
                return resolved.getRoot().resolve(moduleDir)
                        .resolve("src/test/resources")
                        .resolve(resolved.subpath(i + 3, resolved.getNameCount()));
            }
        }
        return resolved;
    }

    /** Mirrors the legacy tree onto the golden resource directory and removes stale entries. */
    static void mirrorLegacyTree(Path actualRoot, Path goldenRoot) throws IOException {
        if (!Files.isDirectory(actualRoot)) {
            throw new IOException("actual tree missing: " + actualRoot);
        }
        Files.createDirectories(goldenRoot);

        Set<String> actualRel = new LinkedHashSet<>();
        Files.walkFileTree(actualRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String rel = actualRoot.relativize(file).toString().replace('\\', '/');
                actualRel.add(rel);
                Path target = goldenRoot.resolve(rel);
                Files.createDirectories(target.getParent());
                Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });

        Set<Path> emptyCandidateDirs = new TreeSet<>(Comparator.reverseOrder());
        Files.walkFileTree(goldenRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String rel = goldenRoot.relativize(file).toString().replace('\\', '/');
                if (!actualRel.contains(rel)) {
                    Files.delete(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                if (!dir.equals(goldenRoot)) {
                    emptyCandidateDirs.add(dir);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        // Deletes empty directories depth-first, so children go before their parents. Deleting a directory
        // that is not empty fails and the failure is ignored.
        for (Path dir : emptyCandidateDirs) {
            try (var list = Files.list(dir)) {
                if (list.findAny().isEmpty()) {
                    Files.delete(dir);
                }
            }
        }
    }
}
