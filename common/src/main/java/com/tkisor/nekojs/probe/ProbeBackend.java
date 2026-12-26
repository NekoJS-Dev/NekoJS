package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Renders the catalog collected by [ProbeCoordinator] for one target language.
/// Implement [#render] in memory and let [#generate] delegate file updates and
/// stale-file cleanup under [#outputDir] to [ProbeOutputCommitter].
///
/// Implementations must be thread-safe and idempotent, and avoid blocking the main thread for long.
public interface ProbeBackend {

    /** Declaration target ID, independent of the frontend's execution language. */
    String languageId();

    /** Backend name, unique within its language, such as {@code "builtin"}; used to select a
     * backend from commands and in conflict reports. */
    String name();

    /**
     * Versioned frontend authoring capabilities this backend can serve. An empty set keeps the
     * backend eligible for legacy command selection but not for an explicit engine pipeline.
     */
    default Set<String> authoringCapabilities() {
        return Set.of();
    }

    /** Default priority when several backends serve the same language (higher wins; default 0). */
    default int priority() {
        return 0;
    }

    /**
     * Whether the backend needs the shared type declaration IR ({@code List<TypeDecl>}). The
     * built-in TypeScript and Python backends both return true, because the IR is the only render
     * source and {@link ProbeCoordinator} builds it through one reflection pass. A third-party
     * backend with its own source of class declarations may return false. Defaults to false.
     */
    default boolean requiresIr() {
        return false;
    }

    /**
     * Contributes and merges editor configuration fragments into each script directory after
     * generation (TypeScript to {@code paths} of jsconfig, Python to {@code extraPaths} of
     * pyrightconfig). {@link ProbeCoordinator} calls it once, after all backends have generated
     * and the external base configuration (WorkspaceGenerator) has been written. Empty by default.
     *
     * <p>An implementation should contribute through the {@code merge*} methods of
     * {@code contributor} and compute relative paths from its own
     * {@link ProbeContext#languageDir()} (the real output directory), so the editor configuration
     * always points at the newest output.
     */
    default void contributeEditorConfig(EditorConfigContributor contributor, ProbeContext ctx) {
    }

    /**
     * Deletes the editor configuration files this backend manages (used by
     * {@code /nekojs probe reset_config}). It deletes only files the backend owns entirely
     * (jsconfig/pyrightconfig/snippets) and leaves files shared with the user such as
     * {@code .vscode/settings.json} alone; the contribution keys there are corrected idempotently
     * by the next contribute. After the deletion,
     * {@code WorkspaceGenerator.createWorkspaceConfigs()} rebuilds the factory base configuration
     * and {@link #contributeEditorConfig} merges it into the full configuration. Empty by default.
     */
    default void resetEditorConfig(NekoJSPaths paths) {
    }

    /**
     * Output directory of this backend: prefers {@code [languages.<languageId>].outputDir} and
     * falls back to {@code <baseDir>/<languageId>}. A backend may override it entirely to use a
     * different layout.
     */
    default Path outputDir(NekoJSPaths paths, ProbeConfig config) {
        return configuredOutputDir(paths, config, languageId());
    }

    /// Resolves the standard layout for workspace creation before a backend has run.
    static Path configuredOutputDir(NekoJSPaths paths, ProbeConfig config, String languageId) {
        String dir = config.language(languageId).map(ProbeConfig.LanguageConfig::outputDir).orElse(languageId);
        return paths.gameDir().resolve(config.baseDir()).resolve(dir);
    }

    /// Maps slash-separated paths relative to the output directory to UTF-8 text.
    /// Do not access the disk. Throw if required inputs are missing; [#generate]
    /// reports a render failure without changing previous output.
    Map<String, String> render(ProbeContext ctx);

    /// Validates the paths from [#render] before writing via [ProbeOutputCommitter#commitInPlace].
    /// Invalid paths leave existing output untouched. A write failure may leave a partial update.
    ///
    /// @return the generation result (file count, duration, output directory, warnings)
    default GenerateResult generate(ProbeContext ctx) {
        long start = System.currentTimeMillis();
        Path outputDir = ctx.languageDir();

        Map<String, String> files;
        try {
            files = render(ctx);
        } catch (Exception e) {
            NekoJS.LOGGER.error("Probe [{}] render failed (no disk changes made)", languageId(), e);
            return GenerateResult.failure(outputDir, GenerateResult.messageOf(e));
        }
        if (files == null) {
            return GenerateResult.failure(outputDir, "render returned no files");
        }
        String illegal = ProbeOutputCommitter.firstIllegalRelativePath(files.keySet());
        if (illegal != null) {
            NekoJS.LOGGER.error("Probe [{}] produced an illegal output path: {}", languageId(), illegal);
            return GenerateResult.failure(outputDir, "illegal output path: " + illegal);
        }

        try {
            ProbeOutputCommitter.CommitReport report = ProbeOutputCommitter.commitInPlace(outputDir, files);
            long duration = System.currentTimeMillis() - start;
            NekoJS.LOGGER.info("Probe [{}] generated {} files in {}ms ({} written, {} unchanged, {} stale removed)",
                    languageId(), files.size(), duration,
                    report.written(), report.unchanged(), report.deleted());
            return GenerateResult.withWarnings(
                    GenerateResult.success(files.size(), duration, outputDir), report.warnings());
        } catch (Exception e) {
            NekoJS.LOGGER.error("Probe [{}] write failed (output may be partially updated)", languageId(), e);
            return GenerateResult.failure(outputDir, GenerateResult.messageOf(e));
        }
    }

    /// A successful generation can still report warnings. When present, `outputDir`
    /// identifies the target even if generation failed.
    record GenerateResult(
            boolean success,
            int filesGenerated,
            long durationMs,
            String message,
            Path outputDir,
            List<String> warnings
    ) {
        public GenerateResult {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** Compatible with the old 4-argument call sites (outputDir = null, warnings = empty). */
        public GenerateResult(boolean success, int filesGenerated, long durationMs, String message) {
            this(success, filesGenerated, durationMs, message, null, List.of());
        }

        public static GenerateResult success(int filesGenerated, long durationMs) {
            return new GenerateResult(true, filesGenerated, durationMs, "OK", null, List.of());
        }

        public static GenerateResult success(int filesGenerated, long durationMs, Path outputDir) {
            return new GenerateResult(true, filesGenerated, durationMs, "OK", outputDir, List.of());
        }

        public static GenerateResult failure(String message) {
            return new GenerateResult(false, 0, 0, message, null, List.of());
        }

        /// Reports a failure at the specified output directory.
        public static GenerateResult failure(Path outputDir, String message) {
            return new GenerateResult(false, 0, 0, message, outputDir, List.of());
        }

        /// Uses the exception's `toString()` if its message is blank or absent.
        public static GenerateResult failureOf(Throwable t) {
            return failure(messageOf(t));
        }

        static String messageOf(Throwable t) {
            String m = t.getMessage();
            return m == null || m.isBlank() ? t.toString() : m;
        }

        /** Returns a copy of {@code base} with {@code extra} appended to its warnings. Returns {@code base}
         *  unchanged when there is nothing to add. */
        public static GenerateResult withWarnings(GenerateResult base, List<String> extra) {
            if (extra == null || extra.isEmpty()) return base;
            List<String> merged = new ArrayList<>(base.warnings());
            merged.addAll(extra);
            return new GenerateResult(base.success(), base.filesGenerated(), base.durationMs(), base.message(), base.outputDir(), merged);
        }
    }
}
