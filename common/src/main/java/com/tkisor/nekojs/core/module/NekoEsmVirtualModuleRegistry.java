package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.api.ApiModuleNamespace;
import com.tkisor.nekojs.core.fs.ScriptPathProvider;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Registry of synthetic {@code .mjs} virtual modules rewritten for GraalJS native ESM loading. */
public final class NekoEsmVirtualModuleRegistry implements NekoVirtualModuleView {
    private final Path root;
    private final Map<String, String> sources = new ConcurrentHashMap<>();
    private final Map<String, String> displayPaths = new ConcurrentHashMap<>();
    private final Map<String, String> displayPathsByFileName = new ConcurrentHashMap<>();
    /** Maps a filename hash of an .mjs file to the current module key for that entry. */
    private final Map<String, String> keyByFileName = new ConcurrentHashMap<>();
    private final Map<String, Integer> generations = new ConcurrentHashMap<>();
    /// Script owners by virtual path. Shared modules have no entry.
    private final Map<String, ScriptType> types = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> variantsByModule = new ConcurrentHashMap<>();

    public NekoEsmVirtualModuleRegistry(Path gameRoot) {
        Path canonicalGameRoot = gameRoot.normalize().toAbsolutePath();
        try {
            canonicalGameRoot = canonicalGameRoot.toRealPath();
        } catch (IOException ignored) {
            // A not-yet-created root still has a stable lexical identity.
        }
        this.root = canonicalGameRoot.resolve(".native_esm_modules").normalize().toAbsolutePath();
    }

    public URI uri(String moduleId) {
        return path(moduleId).toUri();
    }

    URI registeredUri(String filename) throws IOException {
        String key = filename == null ? null : keyByFileName.get(filename);
        if (key == null || !sources.containsKey(key)) throw new IOException("Virtual module is no longer available");
        return Path.of(key).toUri();
    }

    public URI register(String moduleId, String source) {
        Path path = path(moduleId);
        String key = path.toString();
        String displayPath = displayPathForModuleId(moduleId);
        sources.put(key, source == null ? "" : source);
        displayPaths.put(key, displayPath);
        putFileNameEntry(key, displayPath);
        ScriptType type = scriptTypeOf(moduleId);
        if (type != null) {
            types.put(key, type);
        }
        trackVariant(moduleId);
        return path.toUri();
    }

    public void reserve(String moduleId) {
        Path path = path(moduleId);
        String key = path.toString();
        String displayPath = displayPathForModuleId(moduleId);
        sources.putIfAbsent(key, "");
        displayPaths.putIfAbsent(key, displayPath);
        putFileNameEntryIfAbsent(key, displayPath);
        ScriptType type = scriptTypeOf(moduleId);
        if (type != null) {
            types.putIfAbsent(key, type);
        }
        trackVariant(moduleId);
    }

    private void trackVariant(String moduleId) {
        if (moduleId == null) return;
        for (String suffix : List.of("#cjs-interop", "#esm-runtime", "#esm-deferred", "#namespace-capture")) {
            int index = moduleId.indexOf(suffix);
            if (index <= 0) continue;
            variantsByModule.computeIfAbsent(moduleId.substring(0, index),
                    ignored -> ConcurrentHashMap.newKeySet()).add(moduleId);
            return;
        }
    }

    public boolean isVirtualModule(Path path) {
        return source(path) != null;
    }

    public boolean isVirtualDirectory(Path path) {
        return path != null && path.normalize().toAbsolutePath().equals(root);
    }

    public boolean isVirtualPath(Path path) {
        return path != null && path.normalize().toAbsolutePath().startsWith(root);
    }

    public String source(Path path) {
        if (path == null) {
            return null;
        }
        return sources.get(path.normalize().toAbsolutePath().toString());
    }

    public String displayPath(Path path) {
        if (path == null) {
            return null;
        }
        String displayPath = displayPaths.get(path.normalize().toAbsolutePath().toString());
        if (displayPath != null) {
            return displayPath;
        }
        Path fileName = path.getFileName();
        return fileName == null ? null : displayPathsByFileName.get(fileName.toString());
    }

    public String displayPath(String pathOrUri) {
        if (pathOrUri == null || pathOrUri.isBlank()) {
            return null;
        }
        String normalized = pathOrUri.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String fileName = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        int query = fileName.indexOf('?');
        if (query >= 0) {
            fileName = fileName.substring(0, query);
        }
        int fragment = fileName.indexOf('#');
        if (fragment >= 0) {
            fileName = fileName.substring(0, fragment);
        }
        return displayPathsByFileName.get(fileName);
    }

    public void invalidate(String moduleId) {
        if (moduleId == null || moduleId.isBlank()) return;
        invalidateSingle(moduleId);
        Set<String> variants = variantsByModule.remove(moduleId);
        if (variants != null) {
            for (String variant : variants) {
                invalidateSingle(variant);
            }
        }
    }

    private void invalidateSingle(String moduleId) {
        Path path = path(moduleId);
        String key = path.toString();
        sources.remove(key);
        displayPaths.remove(key);
        removeFileNameEntry(key);
        types.remove(key);
        generations.merge(moduleId, 1, Integer::sum);
    }

    public void clear() {
        sources.clear();
        displayPaths.clear();
        displayPathsByFileName.clear();
        keyByFileName.clear();
        generations.clear();
        types.clear();
        variantsByModule.clear();
    }

    /// Clears modules and generation counters for one script type, leaving shared modules
    /// and other types intact. Passing `null` clears the entire registry.
    public void clear(ScriptType type) {
        if (type == null) {
            clear();
            return;
        }
        List<String> keys = new ArrayList<>();
        types.forEach((key, entryType) -> {
            if (entryType == type) {
                keys.add(key);
            }
        });
        for (String key : keys) {
            sources.remove(key);
            displayPaths.remove(key);
            removeFileNameEntry(key);
            types.remove(key);
        }
        generations.keySet().removeIf(moduleId -> scriptTypeOf(moduleId) == type);
        variantsByModule.keySet().removeIf(moduleId -> scriptTypeOf(moduleId) == type);
    }

    public Path root() {
        return root;
    }

    private void putFileNameEntry(String key, String displayPath) {
        String fileName = fileNameOfKey(key);
        if (fileName == null) {
            return;
        }
        displayPathsByFileName.put(fileName, displayPath);
        keyByFileName.put(fileName, key);
    }

    private void putFileNameEntryIfAbsent(String key, String displayPath) {
        String fileName = fileNameOfKey(key);
        if (fileName == null) {
            return;
        }
        displayPathsByFileName.putIfAbsent(fileName, displayPath);
        keyByFileName.putIfAbsent(fileName, key);
    }

    private void removeFileNameEntry(String key) {
        String fileName = fileNameOfKey(key);
        if (fileName == null) {
            return;
        }
        if (key.equals(keyByFileName.get(fileName))) {
            displayPathsByFileName.remove(fileName);
            keyByFileName.remove(fileName);
        }
    }

    private static String fileNameOfKey(String key) {
        Path fileName = Path.of(key).getFileName();
        return fileName == null ? null : fileName.toString();
    }

    private Path path(String moduleId) {
        return root.resolve(stableKey(versionedModuleId(moduleId)) + ".mjs").normalize().toAbsolutePath();
    }

    private String versionedModuleId(String moduleId) {
        return (moduleId == null ? "module" : moduleId) + "#v" + generations.getOrDefault(moduleId, 0);
    }

    private String displayPathForModuleId(String moduleId) {
        if (moduleId == null || moduleId.isBlank()) {
            return "<native-esm>";
        }
        String normalized = moduleId.replace('\\', '/');
        if (isSharedVirtualModule(normalized)) {
            return normalized;
        }
        try {
            Path parsed = root.getFileSystem().getPath(normalized);
            Path path = parsed.isAbsolute() ? parsed.normalize().toAbsolutePath() : root.getParent().resolve(parsed).normalize().toAbsolutePath();
            return root.getParent().relativize(path).toString().replace('\\', '/');
        } catch (Exception ignored) { // path resolution fails → return raw normalized string
            return normalized;
        }
    }

    /// Resolves script ownership from the path before the first `#` suffix.
    /// Returns `null` for shared modules and paths without a recognized script layout.
    private ScriptType scriptTypeOf(String moduleId) {
        if (moduleId == null || moduleId.isBlank()) {
            return null;
        }
        String base = moduleId;
        int hash = base.indexOf('#');
        if (hash >= 0) {
            base = base.substring(0, hash);
        }
        base = base.replace('\\', '/');
        if (isSharedVirtualModule(base)) {
            return null;
        }
        int slash = base.indexOf('/');
        if (slash < 0) {
            return null;
        }
        Path parsed = root.getFileSystem().getPath(base);
        Path resolved = parsed.isAbsolute() ? parsed : root.getParent().resolve(parsed);
        return ScriptPathProvider.typeOf(resolved);
    }

    /** Recognizes shared Java, Node, and reserved engine modules before filesystem ownership lookup. */
    private static boolean isSharedVirtualModule(String moduleId) {
        return moduleId.startsWith("java:") || moduleId.startsWith("java.")
                || moduleId.startsWith("java/") || moduleId.startsWith("node:")
                || moduleId.startsWith("script-module:") || ApiModuleNamespace.isReserved(moduleId);
    }

    private static String stableKey(String moduleId) {
        String value = moduleId == null ? "module" : moduleId;
        return NekoModuleHash.sha256(value).substring(0, 32);
    }
}
