package com.tkisor.nekojs.script;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalog;
import com.tkisor.nekojs.api.catalog.NekoSnippetJson;
import com.tkisor.nekojs.api.catalog.TypeOutputLayout;
import com.tkisor.nekojs.api.workspace.JSConfigModel;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.probe.FileEditorConfigContributor;
import com.tkisor.nekojs.probe.ProbeBackend;
import com.tkisor.nekojs.probe.ProbeCoordinator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Generates the workspace config files (README, jsconfig.json and others). This is platform
 * independent. Before a jsconfig.json model is written, the {@link NekoJSPlugin#modifyWorkspaceConfig}
 * hook lets plugins modify it (triggered once per ScriptType). The JSX compiler options follow the
 * engine config ({@link ClassFilter#INSTANCE} jsxAutomaticRuntime), so IDE type checking uses the
 * same JSX transform as the runtime.
 */
public final class WorkspaceGenerator {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static void setupWorkspace() {
        createReadme();
        // Seed probe.toml so it is available before the first probe command.
        ProbeCoordinator.ensureConfigFile();
    }

    public static void createReadme() {
        if (Files.notExists(NekoJSPaths.get().readme())) {
            try {
                String content = """
                    === NekoJS Script Directory Guide ===
                    - startup_scripts: Loaded during game startup. Used for registering items and blocks. Changes require a full game restart.
                    - server_scripts: Executed when the world/server loads. Used for recipes and event handling. Reload with /nekojs reload server.
                    - client_scripts: Runs on the client only. Used for GUI, key bindings, etc.
                    - test_scripts: Explicit smoke/regression scripts. Run with /nekojs test; they are not loaded by normal startup or reload.
                    - packs: Optional script packs. Each pack is a folder with a manifest.json plus its own startup/server/client/test_scripts subfolders; load order is packs first, then the flat folders above.
                    - Signed and server-cache packs are not modified by workspace generation. Include any pack-local IDE configuration before signing the pack.
                    - Note: Probe generates TypeScript declarations (.d.ts) under %s/typescript by default. See config/probe.toml for custom paths. Do not edit generated files.
                    - Tip: Write .ts (or add // @ts-check at the top of a .js file) to enable editor type-checking; run /nekojs view_all_errors in-game to inspect script errors.
                    """.formatted(NekoJSPaths.get().probeDir().getFileName()).trim();
                Files.writeString(NekoJSPaths.get().readme(), content);
            } catch (IOException ex) {
                NekoJS.LOGGER.error("Failed to create README.txt", ex);
            }
        }
    }

    public static void createWorkspaceConfigs() {
        NekoJSPaths paths = NekoJSPaths.get();
        Path tsOut = ProbeBackend.configuredOutputDir(paths, ProbeCoordinator.config(), "typescript");
        forEachScriptDirectory(paths, (type, dir) -> createConfigForEnv(type, dir, tsOut));
        writeConfigIfMissing(paths.probeDir().resolve("jsconfig.json"), buildProbeConfig(paths.probeDir(), tsOut));
        createSnippets();
    }

    /// Visits the same writable projects for initial creation and successful Probe refreshes.
    public static void forEachScriptDirectory(NekoJSPaths paths, BiConsumer<ScriptType, Path> action) {
        action.accept(ScriptType.SERVER, paths.serverScripts());
        action.accept(ScriptType.CLIENT, paths.clientScripts());
        action.accept(ScriptType.STARTUP, paths.startupScripts());
        action.accept(ScriptType.TEST, paths.testScripts());

        // Standalone Probe projects must not update packs mounted in another game directory.
        if (!paths.gameDir().equals(NekoJSPaths.get().gameDir())) return;
        for (ScriptPack pack : ScriptPackRegistry.get().enabledPacks()) {
            if (pack.manifest().signature() != null
                    || (pack.scope() != ScriptPackScope.GLOBAL && pack.scope() != ScriptPackScope.WORLD)
                    || Files.isSymbolicLink(pack.root())) {
                continue;
            }
            for (ScriptType type : ScriptType.all()) {
                Path dir = pack.scriptsDirFor(type);
                if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                    action.accept(type, dir);
                }
            }
        }
    }

    private static void createConfigForEnv(ScriptType scriptType, Path scriptDir, Path tsOut) {
        JSConfigModel model = buildConfigForEnv(scriptType, scriptDir, tsOut);

        for (NekoJSPlugin plugin : NekoJSBasePluginManager.getPlugins()) {
            try {
                plugin.modifyWorkspaceConfig(model, scriptType.name);
            } catch (Throwable t) {
                NekoJS.LOGGER.error("Plugin {} failed modifyWorkspaceConfig for {}",
                        plugin.getClass(), scriptType.name, t);
            }
        }

        Path configPath = scriptDir.resolve("jsconfig.json");
        writeConfigIfMissing(configPath, model);
    }

    /**
     * Writes a workspace config only when it does not exist yet: reloads, validation and migration
     * must never overwrite or delete a config the user edited in their external IDE. Returns true
     * when the file was written.
     */
    static boolean writeConfigIfMissing(Path configPath, JSConfigModel model) {
        if (Files.notExists(configPath)) {
            try {
                Files.writeString(configPath, GSON.toJson(model), StandardOpenOption.CREATE_NEW);
                NekoJS.LOGGER.info("Generated default IDE workspace config at {}; later edits by the user are kept as-is",
                        configPath);
                return true;
            } catch (IOException e) {
                NekoJS.LOGGER.error("Failed to create config file: {}", configPath, e);
            }
        }
        return false;
    }

    /// Builds the script directory's configuration without writing files or invoking plugins.
    public static JSConfigModel buildConfigForEnv(ScriptType scriptType, Path scriptDir, Path tsOut) {
        String rel = relativeOutput(scriptDir, tsOut);
        JSConfigModel model = declarationConfig(rel, List.of(scriptType));
        model.compilerOptions.typeRoots = List.of(rel + "/@package", "../node_modules/@types");
        List<String> includes = new ArrayList<>(model.include);
        includes.add(rel + "/@package/**/*.d.ts");
        includes.add(rel + "/@manual/**/*.d.ts");
        includes.add(rel + "/@side-only/" + scriptType.name + "/**/*.d.ts");
        includes.add(rel + "/@nekojs/managed/" + scriptType.name + "/**/*.d.ts");
        model.include = includes;
        return model;
    }

    /// Configures one project for all sides, including declarations outside the default Probe directory.
    public static JSConfigModel buildProbeConfig(Path probeDir, Path tsOut) {
        String rel = relativeOutput(probeDir, tsOut);
        JSConfigModel model = declarationConfig(rel, ScriptType.all());
        model.include = List.of(rel + "/**/*.d.ts");
        return model;
    }

    private static JSConfigModel declarationConfig(String rel, List<ScriptType> sides) {
        JSConfigModel model = new JSConfigModel();
        applyEngineJsxRuntime(model);
        Map<String, List<String>> paths = model.compilerOptions.paths;
        paths.put("java:*", List.of(rel + "/@package/*"));
        for (ScriptType st : sides) {
            String sideBase = rel + "/@side-only/" + st.name;
            paths.put("@side-only/" + st.name, List.of(sideBase));
            paths.put("@side-only/" + st.name + "/*", List.of(sideBase + "/*"));
        }
        paths.put("@special", List.of(rel + "/@special"));
        paths.put("@special/*", List.of(rel + "/@special/*"));
        return model;
    }

    /// TypeScript resolves path substitutions without a base URL only with a relative prefix.
    public static String relativeOutput(Path project, Path output) {
        String rel = FileEditorConfigContributor.relativePosix(project, output);
        if (rel.isEmpty()) return ".";
        return rel.equals("..") || rel.startsWith("../") ? rel : "./" + rel;
    }

    /// Match the editor's JSX mode to the runtime compiler's classic or automatic transform.
    private static void applyEngineJsxRuntime(JSConfigModel model) {
        if (ClassFilter.INSTANCE.config().jsxAutomaticRuntime()) {
            model.useAutomaticJsxRuntime();
        }
    }

    private static void createSnippets() {
        TypeOutputLayout layout = NekoScriptCatalog.outputLayout();
        if (layout == null) {
            // Without a catalog layout there is no destination for snippets.
            NekoJS.LOGGER.debug("No catalog output layout available, skipping snippets file creation");
            return;
        }
        Path snippetsPath = layout.snippetsPath();
        try {
            Files.createDirectories(snippetsPath.getParent());
            Files.writeString(snippetsPath, GSON.toJson(NekoSnippetJson.vscodeSnippets()));
        } catch (IOException e) {
            NekoJS.LOGGER.error("Failed to create snippets file: {}", snippetsPath, e);
        }
    }

    private WorkspaceGenerator() {}
}
