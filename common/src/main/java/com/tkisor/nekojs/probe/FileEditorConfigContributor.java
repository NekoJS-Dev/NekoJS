package com.tkisor.nekojs.probe;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.tkisor.nekojs.api.workspace.JSConfigModel;
import com.tkisor.nekojs.core.error.Diagnostics;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.util.AtomicFiles;
import com.tkisor.nekojs.probe.events.Snippet;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// A file-backed [EditorConfigContributor]. Repeated runs refresh probe-managed settings
/// while preserving unrelated user settings in valid JSON objects.
/// [#mergeVscodeSettings] updates backend contributions; [#refreshManagedEntries] keeps
/// user entries in `include` and `typeRoots`.
public final class FileEditorConfigContributor implements EditorConfigContributor {

    private static final Gson GSON =
            new GsonBuilder().setPrettyPrinting().create();

    @Override
    public void mergeJsConfig(Path file, JSConfigModel model) {
        updateJsConfig(file, model.compilerOptions.paths, model.include,
                model.compilerOptions.typeRoots, model.typeAcquisition.enable);
    }

    @Override
    public void mergeJsConfigPaths(Path file, Map<String, List<String>> aliases) {
        if (aliases != null && !aliases.isEmpty()) updateJsConfig(file, aliases, null, null, null);
    }

    @Override
    public void mergeJsConfigIncludes(Path file, List<String> includes) {
        if (includes != null && !includes.isEmpty()) updateJsConfig(file, Map.of(), includes, null, null);
    }

    @Override
    public void mergeJsConfigTypeRoots(Path file, List<String> typeRoots) {
        if (typeRoots != null && !typeRoots.isEmpty()) updateJsConfig(file, Map.of(), null, typeRoots, null);
    }

    @Override
    public void mergeJsConfigTypeAcquisition(Path file, boolean enable) {
        updateJsConfig(file, Map.of(), null, null, enable);
    }

    /// Read the old aliases before replacing them and publish all changes in a single write.
    private static void updateJsConfig(Path file, Map<String, List<String>> aliases,
                                       List<String> includes, List<String> typeRoots, Boolean acquire) {
        try {
            if (Files.isSymbolicLink(file)) {
                throw new IOException("[NEKO-4068] Cannot replace a linked jsconfig.json");
            }
            String previous = Files.notExists(file) ? null : Files.readString(file);
            JsonObject root = previous == null ? new JsonObject() : parseJsConfig(previous);
            if (previous == null && includes != null && !aliases.isEmpty()) {
                root.add("compilerOptions", GSON.toJsonTree(new JSConfigModel.CompilerOptions()));
            }
            JsonObject options = asObject(root, "compilerOptions");
            JsonObject paths = aliases.isEmpty() ? new JsonObject() : asObject(options, "paths");
            if (includes != null) {
                refreshManagedEntries(root, "include", includes, priorEntries(paths, aliases, includes));
            }
            if (typeRoots != null) {
                refreshManagedEntries(options, "typeRoots", typeRoots, priorEntries(paths, aliases, typeRoots));
            }
            aliases.forEach((name, targets) -> paths.add(name, GSON.toJsonTree(targets)));
            if (acquire != null) {
                root.add("typeAcquisition", GSON.toJsonTree(Map.of("enable", acquire)));
            }
            reconcileJsxRuntime(options);
            String updated = GSON.toJson(root);
            if (!updated.equals(previous)) {
                AtomicFiles.writeBytes(file, updated.getBytes(StandardCharsets.UTF_8), "jsconfig-", false);
            }
        } catch (Exception ex) {
            Diagnostics.report("probe-editor-config", Diagnostics.Severity.WARN,
                    "[NEKO-4068] Could not merge Probe editor settings. Configuration left unchanged at " + file, ex);
        }
    }

    private static JsonObject parseJsConfig(String content) throws IOException {
        // Avoid lenient parsing that would silently discard comments or repair a half-written file.
        try (JsonReader reader = new JsonReader(new StringReader(content))) {
            JsonElement element = GSON.getAdapter(JsonElement.class).read(reader);
            if (!element.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new JsonParseException("[NEKO-4068] Expected one JSON object in jsconfig.json");
            }
            return element.getAsJsonObject();
        }
    }

    @Override
    public void mergePyrightExtraPaths(Path pyrightFile, List<String> extraPaths) {
        if (extraPaths == null || extraPaths.isEmpty()) return;
        try {
            JsonObject root = readJsonOrEmpty(pyrightFile);
            boolean fresh = root.size() == 0;
            if (fresh) {
                // A fresh file gets defaults that give a friendlier completion experience; an existing
                // file keeps the user's typeCheckingMode untouched
                root.addProperty("typeCheckingMode", "basic");
                root.addProperty("reportMissingModuleSource", "none");
            }
            JsonArray arr = root.has("extraPaths") && root.get("extraPaths").isJsonArray()
                    ? root.getAsJsonArray("extraPaths") : new JsonArray();
            Set<String> existing = new LinkedHashSet<>();
            for (JsonElement el : arr) {
                if (el.isJsonPrimitive()) existing.add(el.getAsString());
            }
            for (String p : extraPaths) {
                if (existing.add(p)) arr.add(p);
            }
            root.add("extraPaths", arr);
            writeJson(pyrightFile, root);
        } catch (Exception ex) {
            Diagnostics.report("probe-editor-config", Diagnostics.Severity.WARN,
                    "pyrightconfig 合并失败（" + pyrightFile + "）：Pylance 可能不认识 probe 输出目录", ex);
        }
    }

    @Override
    public void mergeVscodePythonExtraPaths(Path settingsFile, List<String> extraPaths) {
        if (extraPaths == null || extraPaths.isEmpty()) return;
        // Backward-compatible entry point: delegates to the generic injection. languageServer is
        // pinned to Pylance only while the user has not chosen explicitly ("Default" falls back
        // to Jedi in some environments, and Jedi does not read pyrightconfig/extraPaths).
        mergeVscodeSettings(settingsFile, List.of(
                new VscodeSetting("python.languageServer", "Pylance", VscodeSettingMerge.SET_IF_ABSENT),
                new VscodeSetting("python.analysis.extraPaths", extraPaths, VscodeSettingMerge.EXTEND_STRING_ARRAY)));
    }

    @Override
    public void mergeVscodeSettings(Path settingsFile, List<VscodeSetting> settings) {
        if (settings == null || settings.isEmpty()) return;
        try {
            JsonObject root = readJsonOrEmpty(settingsFile);
            boolean changed = false;
            for (VscodeSetting setting : settings) {
                changed |= applyVscodeSetting(root, setting);
            }
            if (changed) writeJson(settingsFile, root);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            Diagnostics.report("probe-editor-config", Diagnostics.Severity.WARN,
                    "vscode settings 合并失败（" + settingsFile + "）", ex);
        }
    }

    private static boolean applyVscodeSetting(JsonObject root, VscodeSetting setting) {
        String[] parts = setting.key().split("\\.");
        JsonObject cursor = root;
        for (int i = 0; i < parts.length - 1; i++) {
            JsonElement next = cursor.get(parts[i]);
            if (next != null && next.isJsonObject()) {
                cursor = next.getAsJsonObject();
            } else {
                JsonObject child = new JsonObject();
                cursor.add(parts[i], child);
                cursor = child;
            }
        }
        String leaf = parts[parts.length - 1];
        JsonElement value = GSON.toJsonTree(setting.value());
        return switch (setting.mode()) {
            case SET -> {
                if (value.equals(cursor.get(leaf))) {
                    yield false;
                }
                cursor.add(leaf, value);
                yield true;
            }
            case SET_IF_ABSENT -> {
                if (cursor.has(leaf)) {
                    yield false;
                }
                cursor.add(leaf, value);
                yield true;
            }
            case MERGE_OBJECT -> {
                if (!value.isJsonObject()) {
                    throw new IllegalArgumentException("MERGE_OBJECT contribution must be an object: " + setting.key());
                }
                JsonElement existing = cursor.get(leaf);
                if (existing != null && existing.isJsonObject()) {
                    yield mergeObjects(existing.getAsJsonObject(), value.getAsJsonObject());
                }
                cursor.add(leaf, value);
                yield true;
            }
            case EXTEND_STRING_ARRAY -> {
                if (!value.isJsonArray()) {
                    throw new IllegalArgumentException(
                            "EXTEND_STRING_ARRAY contribution must be an array: " + setting.key());
                }
                JsonElement existing = cursor.get(leaf);
                if (existing == null || !existing.isJsonArray()) {
                    cursor.add(leaf, value);
                    yield true;
                }
                yield appendUniqueStrings(existing.getAsJsonArray(), value.getAsJsonArray());
            }
        };
    }

    /** Recursively merges two JSON objects: leaves of incoming replace or are added, other
     * existing leaves (from the user or other backends) are kept. */
    private static boolean mergeObjects(JsonObject target, JsonObject incoming) {
        boolean changed = false;
        for (var e : incoming.entrySet()) {
            JsonElement inc = e.getValue();
            JsonElement cur = target.get(e.getKey());
            if (inc.isJsonObject() && cur != null && cur.isJsonObject()) {
                changed |= mergeObjects(cur.getAsJsonObject(), inc.getAsJsonObject());
            } else if (!inc.equals(cur)) {
                target.add(e.getKey(), inc);
                changed = true;
            }
        }
        return changed;
    }

    /** Appends the strings of incoming to target, deduplicated by literal value; existing entries,
     * including the user's, are left alone. */
    private static boolean appendUniqueStrings(JsonArray target, JsonArray incoming) {
        Set<String> existing = new LinkedHashSet<>();
        for (JsonElement el : target) {
            if (el.isJsonPrimitive()) existing.add(el.getAsString());
        }
        boolean changed = false;
        for (JsonElement el : incoming) {
            if (!el.isJsonPrimitive() || !existing.add(el.getAsString())) continue;
            target.add(el);
            changed = true;
        }
        return changed;
    }

    @Override
    public void mergeVscodeSnippets(Path snippetsFile, List<Snippet> snippets) {
        if (snippets == null || snippets.isEmpty()) return;
        try {
            JsonObject root = readJsonOrEmpty(snippetsFile);
            for (Snippet s : snippets) {
                JsonObject entry = new JsonObject();
                entry.addProperty("prefix", s.prefix());
                JsonArray body = new JsonArray();
                for (String line : s.body().split("\n", -1)) body.add(line);
                entry.add("body", body);
                if (s.description() != null) entry.addProperty("description", s.description());
                root.add(s.name(), entry); // Snippet names owned by probe are replaced; user snippets are kept
            }
            writeJson(snippetsFile, root);
        } catch (Exception ex) {
            Diagnostics.report("probe-editor-config", Diagnostics.Severity.WARN,
                    "代码片段合并失败（" + snippetsFile + "）", ex);
        }
    }

    // -------------------- Internals --------------------

    private static final Set<String> SCRIPT_FILE_GLOBS = Set.copyOf(new JSConfigModel().include);

    /// The old alias identifies the exact output prefix, including custom base directories.
    /// Only replace entries corresponding to the globs or roots this project contributes now.
    private static Set<String> priorEntries(JsonObject paths, Map<String, List<String>> aliases,
                                             List<String> contributed) {
        boolean mixin = aliases.containsKey("nekojs/mixin");
        String key = mixin ? "nekojs/mixin" : "java:*";
        String suffix = mixin ? "/@mixin/index.d.ts" : "/@package/*";
        JsonElement old = paths.get(key);
        List<String> targets = aliases.get(key);
        if (old == null || !old.isJsonArray() || old.getAsJsonArray().size() != 1
                || targets == null || targets.size() != 1) return Set.of();
        String before = old.getAsJsonArray().get(0).getAsString();
        String after = targets.getFirst();
        if (!before.endsWith(suffix) || !after.endsWith(suffix)) return Set.of();

        String previous = before.substring(0, before.length() - suffix.length());
        String current = after.substring(0, after.length() - suffix.length());
        Set<String> stale = new LinkedHashSet<>();
        for (String entry : contributed) {
            if (entry.startsWith(current + "/")) stale.add(previous + entry.substring(current.length()));
        }
        // The original all-sides project scanned the whole Probe directory.
        if (aliases.containsKey("@side-only/client") && aliases.containsKey("@side-only/server")) {
            stale.add("./**/*.d.ts");
        }
        return stale;
    }

    /// Places current contributions first, then appends distinct user entries in their original order.
    private static void refreshManagedEntries(JsonObject parent, String key, List<String> contributed,
                                              Set<String> prior) {
        Set<String> entries = new LinkedHashSet<>(contributed);
        JsonElement existing = parent.get(key);
        if (existing != null) {
            if (!existing.isJsonArray()) throw invalidStringArray(key);
            for (JsonElement element : existing.getAsJsonArray()) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) throw invalidStringArray(key);
                String entry = element.getAsString();
                if (prior.contains(entry) || isLegacyEntry(key, entry)) continue;
                entries.add(entry);
            }
        }
        parent.add(key, GSON.toJsonTree(entries));
    }

    private static boolean isLegacyEntry(String key, String entry) {
        if (key.equals("include") && SCRIPT_FILE_GLOBS.contains(entry)) return true;
        String path = entry;
        while (path.startsWith("../")) path = path.substring(3);
        if (path.startsWith("./")) path = path.substring(2);
        if (!path.startsWith(".neko_probe/")) return false;
        return key.equals("include") || path.endsWith("/@package") || path.endsWith("/@mixin");
    }

    private static JsonParseException invalidStringArray(String key) {
        return new JsonParseException("[NEKO-4068] Expected a string array for " + key);
    }

    /// Applies the [JSConfigModel] settings for the JSX mode selected by [ClassFilter#INSTANCE]
    /// and removes options specific to the other mode.
    private static void reconcileJsxRuntime(JsonObject compilerOptions) {
        JSConfigModel template = new JSConfigModel();
        if (ClassFilter.INSTANCE.config().jsxAutomaticRuntime()) {
            template.useAutomaticJsxRuntime();
        }
        JSConfigModel.CompilerOptions opts = template.compilerOptions;
        compilerOptions.addProperty("jsx", opts.jsx);
        putOrRemove(compilerOptions, "jsxFactory", opts.jsxFactory);
        putOrRemove(compilerOptions, "jsxFragmentFactory", opts.jsxFragmentFactory);
        putOrRemove(compilerOptions, "jsxImportSource", opts.jsxImportSource);
    }

    private static void putOrRemove(JsonObject obj, String key, String value) {
        if (value == null) obj.remove(key);
        else obj.addProperty(key, value);
    }

    private static JsonObject asObject(JsonObject parent, String key) {
        JsonElement el = parent.get(key);
        if (el != null && el.isJsonObject()) return el.getAsJsonObject();
        if (el != null) throw new JsonParseException("[NEKO-4068] Expected a JSON object for " + key);
        JsonObject obj = new JsonObject();
        parent.add(key, obj);
        return obj;
    }

    private static JsonObject readJsonOrEmpty(Path file) throws IOException {
        if (!Files.exists(file)) return new JsonObject();
        try (var reader = Files.newBufferedReader(file)) {
            JsonElement el = JsonParser.parseReader(reader);
            return (el != null && el.isJsonObject()) ? el.getAsJsonObject() : new JsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            // Corrupt configuration file: rebuild from empty instead of throwing, so one bad edit
            // does not permanently block probe
            return new JsonObject();
        }
    }

    private static void writeJson(Path file, JsonObject root) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(root));
    }

    /**
     * Computes the relative path from {@code from} to {@code to} and returns it with POSIX slashes
     * (for relative references in jsconfig/pyrightconfig). Both sides are first brought to their
     * canonical form (existing path: toRealPath; missing path: the joined form). On Windows, mixing
     * an 8.3 short name ({@code RUNNER~1}) with the long toRealPath name otherwise makes
     * relativize climb to the drive root and produce a garbage absolute path.
     */
    public static String relativePosix(Path from, Path to) {
        return NekoJSPaths.canonicalForm(from).relativize(NekoJSPaths.canonicalForm(to))
                .toString().replace('\\', '/');
    }

    /** Convenience: the relative POSIX path from {@link NekoJSPaths#root()} to the given directory. */
    public static String relativeFromRoot(NekoJSPaths paths, Path to) {
        return relativePosix(paths.root(), to);
    }
}
