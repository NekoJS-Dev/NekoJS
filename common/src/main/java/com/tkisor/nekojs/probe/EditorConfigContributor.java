package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.api.workspace.JSConfigModel;
import com.tkisor.nekojs.probe.events.Snippet;

import java.util.List;
import java.util.Map;
import java.nio.file.Path;

/// Collects editor settings and snippets from Probe backends for merging into workspace files.
public interface EditorConfigContributor {

    /// Refreshes related settings together so a contributor can identify entries from the prior output.
    default void mergeJsConfig(Path jsconfigFile, JSConfigModel model) {
        mergeJsConfigPaths(jsconfigFile, model.compilerOptions.paths);
        mergeJsConfigIncludes(jsconfigFile, model.include);
        if (model.compilerOptions.typeRoots != null) {
            mergeJsConfigTypeRoots(jsconfigFile, model.compilerOptions.typeRoots);
        }
        mergeJsConfigTypeAcquisition(jsconfigFile, model.typeAcquisition.enable);
    }

    /**
     * Merges path aliases into {@code compilerOptions.paths} of the given {@code jsconfig.json}.
     *
     * @param jsconfigFile target jsconfig.json, created if missing
     * @param pathAliases  alias to candidate path list; probe-owned keys replace the old value,
     *                     user-defined keys are kept
     */
    void mergeJsConfigPaths(Path jsconfigFile, Map<String, List<String>> pathAliases);

    /// Refreshes managed `include` globs, then retains distinct user globs in their original order.
    ///
    /// @param jsconfigFile target `jsconfig.json`, created if missing
    /// @param includeGlobs paths relative to the script directory
    void mergeJsConfigIncludes(Path jsconfigFile, List<String> includeGlobs);

    /// Refreshes managed `compilerOptions.typeRoots`, preserving distinct unmanaged entries.
    ///
    /// @param jsconfigFile target `jsconfig.json`, created if missing
    /// @param typeRoots contributed type root directories
    void mergeJsConfigTypeRoots(Path jsconfigFile, List<String> typeRoots);

    /// Replaces the entire top-level `typeAcquisition` object with the requested `enable` setting.
    ///
    /// @param jsconfigFile target `jsconfig.json`, created if missing
    /// @param enable whether to enable automatic type acquisition; the TypeScript backend passes `false`
    default void mergeJsConfigTypeAcquisition(Path jsconfigFile, boolean enable) {}

    /**
     * Merges extraPaths into the given {@code pyrightconfig.json} (deduplicated; a fresh file
     * also gets the default typeCheckingMode).
     *
     * @param pyrightFile target pyrightconfig.json, created if missing
     * @param extraPaths  relative paths to make sure are present
     */
    void mergePyrightExtraPaths(Path pyrightFile, List<String> extraPaths);

    /// Merges distinct `python.analysis.extraPaths` entries into VS Code workspace settings
    /// for Pylance. The Pyright CLI uses `pyrightconfig.json`.
    default void mergeVscodePythonExtraPaths(Path settingsFile, List<String> extraPaths) {}

    /// Applies each contribution's [VscodeSettingMerge] strategy to the workspace settings.
    ///
    /// @param settingsFile target `<workspaceRoot>/.vscode/settings.json`, created if missing
    /// @param settings contributions to merge, applied in order
    default void mergeVscodeSettings(Path settingsFile, List<VscodeSetting> settings) {}

    /** Merge strategy for one leaf key in {@link #mergeVscodeSettings}. */
    enum VscodeSettingMerge {
        /** probe owns this key: always replace it with the contribution (e.g. the TS language
         * service switch). */
        SET,
        /** Write only when the key is absent: keep the user's value once they set it explicitly
         * (e.g. {@code python.languageServer}). */
        SET_IF_ABSENT,
        /** The contribution must be a JSON object: merge it recursively into the existing object,
         * so contributed leaves replace and user or other-backend leaves are kept. */
        MERGE_OBJECT,
        /** The contribution must be a JSON string array: append it to the existing array with
         * string deduplication, keeping user paths. */
        EXTEND_STRING_ARRAY,
    }

    /**
     * One VS Code settings injection: a dotted path (such as {@code python.analysis.extraPaths}),
     * a value and a merge strategy. {@code value} takes any plain value Gson can serialize
     * directly (String/Number/Boolean/List/Map).
     */
    record VscodeSetting(String key, Object value, VscodeSettingMerge mode) {
        public VscodeSetting {
            if (key == null || key.isBlank()) throw new IllegalArgumentException("vscode setting key must not be blank");
            if (mode == null) throw new IllegalArgumentException("vscode setting merge mode must not be null");
        }
    }

    /**
     * Merges editor snippets into a VS Code {@code .code-snippets} file. Snippet names owned by
     * probe are replaced; user snippets are kept.
     *
     * @param snippetsFile target .code-snippets (e.g.
     *                     {@code nekojs/.vscode/nekojs.code-snippets}), created if missing
     * @param snippets     snippets to write
     */
    void mergeVscodeSnippets(Path snippetsFile, List<Snippet> snippets);
}
