package com.tkisor.nekojs.probe.backend.python;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.probe.EditorConfigContributor;
import com.tkisor.nekojs.probe.FileEditorConfigContributor;
import com.tkisor.nekojs.probe.ProbeContext;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import com.tkisor.nekojs.core.error.Diagnostics;
import com.tkisor.nekojs.core.fs.NekoJSPaths;

/// Merges the Python stub path into Pyright and VS Code settings for the game directory,
/// NekoJS root and script workspaces.
final class PythonEditorConfig {

    private PythonEditorConfig() {
    }

    /// Adds the workspace-relative stub path without duplicates.
    /// [EditorConfigContributor#mergeVscodeSettings] keeps existing settings and selects Pylance
    /// only if no language server is configured.
    static void contribute(EditorConfigContributor contributor, ProbeContext ctx) {
        NekoJSPaths paths = ctx.paths();
        Path out = ctx.languageDir();
        contributePyright(contributor, paths.root().resolve("pyrightconfig.json"),
                paths.root().resolve(".vscode").resolve("settings.json"),
                FileEditorConfigContributor.relativePosix(paths.root(), out));
        for (Path scriptDir : List.of(paths.startupScripts(), paths.serverScripts(),
                paths.clientScripts(), paths.testScripts())) {
            contributePyright(contributor, scriptDir.resolve("pyrightconfig.json"),
                    scriptDir.resolve(".vscode").resolve("settings.json"),
                    FileEditorConfigContributor.relativePosix(scriptDir, out));
            mergePyrightConfigsForNestedPythonDirs(contributor, scriptDir, out);
        }
        contributePyright(contributor, paths.gameDir().resolve("pyrightconfig.json"),
                paths.gameDir().resolve(".vscode").resolve("settings.json"),
                FileEditorConfigContributor.relativePosix(paths.gameDir(), out));
    }

    /// Removes `pyrightconfig.json` from the game, NekoJS and script roots. Nested configs and
    /// shared `.vscode/settings.json` files remain in place.
    static void reset(NekoJSPaths paths) {
        for (Path pyright : List.of(
                paths.root().resolve("pyrightconfig.json"),
                paths.gameDir().resolve("pyrightconfig.json"),
                paths.startupScripts().resolve("pyrightconfig.json"),
                paths.serverScripts().resolve("pyrightconfig.json"),
                paths.clientScripts().resolve("pyrightconfig.json"),
                paths.testScripts().resolve("pyrightconfig.json"))) {
            try {
                Files.deleteIfExists(pyright);
            } catch (IOException e) {
                // A stale config may still point to the previous stub directory.
                Diagnostics.report(
                        "probe-python",
                        Diagnostics.Severity.WARN,
                        "删除过期的 pyrightconfig.json 失败（可能被编辑器占用）: " + pyright, e);
            }
        }
    }

    /// Adds the same relative path for the Pyright CLI and Pylance.
    private static void contributePyright(EditorConfigContributor contributor, Path pyrightFile,
                                          Path vscodeSettings, String relativeExtraPath) {
        contributor.mergePyrightExtraPaths(pyrightFile, List.of(relativeExtraPath));
        contributor.mergeVscodeSettings(vscodeSettings, List.of(
                new EditorConfigContributor.VscodeSetting("python.languageServer", "Pylance",
                        EditorConfigContributor.VscodeSettingMerge.SET_IF_ABSENT),
                new EditorConfigContributor.VscodeSetting("python.analysis.extraPaths", List.of(relativeExtraPath),
                        EditorConfigContributor.VscodeSettingMerge.EXTEND_STRING_ARRAY)));
    }

    /// Maximum scan depth relative to a script root.
    private static final int NESTED_SCAN_MAX_DEPTH = 8;

    /// Skip build outputs, dependencies, caches and tool metadata during workspace discovery.
    private static final Set<String> NESTED_SCAN_IGNORED_DIRS = Set.of(
            ".git", ".idea", ".vscode", "__pycache__", "node_modules",
            "build", "dist", "out", "target", ".pnpm-store", ".dsh-tmp");

    /// Pylance looks for configuration at the workspace root. Configure each discovered directory
    /// containing `.py` files relative to its own location so it can open as a separate workspace.
    /// The scan stops at [#NESTED_SCAN_MAX_DEPTH] and skips [#NESTED_SCAN_IGNORED_DIRS].
    private static void mergePyrightConfigsForNestedPythonDirs(EditorConfigContributor contributor,
                                                                Path scriptDir, Path out) {
        if (scriptDir == null || !Files.isDirectory(scriptDir)) {
            return;
        }
        Set<Path> pythonDirs = new TreeSet<>();
        try {
            Files.walkFileTree(scriptDir, Set.of(), NESTED_SCAN_MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(scriptDir)) return FileVisitResult.CONTINUE;
                    Path name = dir.getFileName();
                    return name != null && NESTED_SCAN_IGNORED_DIRS.contains(name.toString())
                            ? FileVisitResult.SKIP_SUBTREE
                            : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    Path name = file.getFileName();
                    if (name != null && name.toString().toLowerCase(Locale.ROOT).endsWith(".py")) {
                        Path parent = file.getParent();
                        if (parent != null && !parent.equals(scriptDir)) {
                            pythonDirs.add(parent);
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            Diagnostics.report(
                    "probe-python",
                    Diagnostics.Severity.WARN,
                    "扫描 " + scriptDir + " 下的嵌套 Python 目录失败，这些子目录将不生成 pyrightconfig.json"
                            + "（Pylance 补全可能不可用）", e);
            return;
        }
        for (Path dir : pythonDirs) {
            contributePyright(contributor, dir.resolve("pyrightconfig.json"),
                    dir.resolve(".vscode").resolve("settings.json"),
                    FileEditorConfigContributor.relativePosix(dir, out));
        }
    }

}
