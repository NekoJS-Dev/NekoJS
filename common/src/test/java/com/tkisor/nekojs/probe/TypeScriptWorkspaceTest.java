package com.tkisor.nekojs.probe;

import com.google.gson.Gson;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.EventCatalogEntry;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.api.catalog.RecipeNamespaceCatalogEntry;
import com.tkisor.nekojs.api.workspace.JSConfigModel;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.probe.backend.typescript.TypeScriptProbeBackend;
import com.tkisor.nekojs.script.WorkspaceGenerator;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TypeScriptWorkspaceTest {
    private static final Gson GSON = new Gson();

    @BeforeAll
    static void initialize() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void serverBarrelExportsOnlyExistingEntryPoints(@TempDir Path temp) {
        var backend = new TypeScriptProbeBackend();
        var event = EventCatalogEntry.ofScriptEvent("LocalEvents", "send", ScriptType.SERVER);
        var namespace = RecipeNamespaceCatalogEntry.of("testcraft", null);
        for (boolean scripted : List.of(false, true)) {
            for (boolean recipes : List.of(false, true)) {
                var snapshot = new NekoScriptCatalogSnapshot(ScriptType.all(), List.of(),
                        scripted ? List.of(event) : List.of(), List.of(), recipes ? List.of(namespace) : List.of(),
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                        null, Map.of());
                var context = new ProbeContext.Of(snapshot, List.of(), ProbeConfig.defaultConfig(),
                        NekoJSPaths.fromGameDir(temp), "typescript", temp.resolve("typescript"));
                var files = backend.render(context);
                String root = files.get("@side-only/server/index.d.ts");
                String events = files.getOrDefault("@side-only/server/events/index.d.ts", "");
                assertEquals(scripted || recipes, root.contains("export * as events"), root);
                assertEquals(scripted, events.contains("namespace LocalEvents"), events);
                assertEquals(recipes, events.contains("export * as recipes"), events);
                assertEquals(recipes, files.containsKey("@side-only/server/events/recipes/index.d.ts"));
                assertFalse(files.get("@side-only/client/index.d.ts").contains("export * as events"));
            }
        }
    }

    /// Produces the projects compiled by `test:probe-workspaces`. Only WORLD skips library checks.
    @Test
    void customOutputRefreshKeepsUserTypesAndResolvesPackImports() throws IOException {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(Path.of("build/probe-ts-workspaces"));
        paths.initFolders();
        var backend = new TypeScriptProbeBackend();
        var contributor = new FileEditorConfigContributor();
        var config = new ProbeConfig(true, "types", ProbeConfig.ScanConfig.defaultScan(),
                Map.of("typescript", new ProbeConfig.LanguageConfig(null, "tsx")));
        var snapshot = LegacyProbeFixture.snapshot();
        var output = backend.outputDir(paths, config);
        var ctx = new ProbeContext.Of(snapshot, List.copyOf(ProbeCoordinator.collectClasses(snapshot, config)),
                config, paths, "typescript", output);
        var result = backend.generate(ctx);
        assertTrue(result.success(), result.message());
        var old = new ProbeContext.Of(snapshot, List.of(), config, paths, "typescript",
                paths.gameDir().resolve("prior/custom"));
        Path mixins = paths.root().resolve("mixins");
        for (Path dir : List.of(paths.probeDir(), mixins, paths.serverScripts())) {
            JSConfigModel user = new JSConfigModel();
            user.compilerOptions.skipLibCheck = false;
            user.compilerOptions.typeRoots = List.of("../team/node_modules/@types");
            user.include = List.of("./custom/**/*.d.ts");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("jsconfig.json"), GSON.toJson(user));
        }
        backend.contributeEditorConfig(contributor, old);
        backend.contributeEditorConfig(contributor, ctx);
        for (Path dir : List.of(paths.probeDir(), mixins, paths.serverScripts())) {
            String project = Files.readString(dir.resolve("jsconfig.json"));
            assertFalse(project.contains("prior/custom"), project);
            assertTrue(project.contains("types/tsx"), project);
            assertTrue(project.contains("../team/node_modules/@types"), project);
            assertTrue(project.contains("./custom/**/*.d.ts"), project);
        }
        addTeamRoot(mixins);
        Files.writeString(mixins.resolve("exercise.ts"), """
                const token: "team" = teamToken;
                // @ts-expect-error Runtime event groups must stay out of the declaration project.
                import { SampleEvents } from 'nekojs:event/versioned';
                """);

        Path global = paths.packsRoot().resolve("demo/server_scripts");
        Path world = paths.gameDir().resolve("saves/w/nekojs_packs/demo/server_scripts");
        for (Path dir : List.of(global, world)) {
            Files.createDirectories(dir);
            addTeamRoot(dir);
            Path file = dir.resolve("jsconfig.json");
            var initial = WorkspaceGenerator.buildConfigForEnv(ScriptType.SERVER, dir, old.languageDir());
            initial.compilerOptions.skipLibCheck = dir.equals(world);
            initial.compilerOptions.typeRoots = List.of(initial.compilerOptions.typeRoots.getFirst(),
                    "../team/node_modules/@types", "../node_modules/@types");
            initial.compilerOptions.paths.put("user/*", List.of("./user/*"));
            Files.writeString(file, GSON.toJson(initial));
            var current = WorkspaceGenerator.buildConfigForEnv(ScriptType.SERVER, dir, output);
            contributor.mergeJsConfig(file, current);
            String once = Files.readString(file);
            assertFalse(once.contains("prior/custom"), once);
            assertTrue(once.contains("user/*"), once);
            contributor.mergeJsConfig(file, current);
            assertEquals(once, Files.readString(file), "Repeated refreshes must not append entries");
            Files.writeString(dir.resolve("exercise.ts"), """
                    import { events, bindings } from '@side-only/server';
                    import { DocumentedRecipes } from '@side-only/server/events/recipes';
                    import { SampleEvents } from 'nekojs:event/versioned';
                    // @ts-expect-error Priority helpers are private to each side's ambient module.
                    import type { $NekoEventPriority } from 'nekojs:event/versioned';
                    import { $LegacyProbeFixture$SampleHelper } from 'java:com/tkisor/nekojs/probe';
                    const token: "team" = teamToken;
                    const good: typeof DocumentedRecipes = events.recipes.DocumentedRecipes;
                    SampleEvents.cancellable(e => $LegacyProbeFixture$SampleHelper.of(e.message));
                    SampleEvents.cancellable(" high ", e => $LegacyProbeFixture$SampleHelper.of(e.message));
                    // @ts-expect-error Invalid priority names must still be rejected.
                    SampleEvents.cancellable("urgent", () => true);
                    // @ts-expect-error The namespace must stay typed even with skipLibCheck enabled.
                    events.missing();
                    // @ts-expect-error A misspelled recipe class is not exported.
                    events.recipes.DocumentedRecipies;
                    // @ts-expect-error Binding members are checked independently.
                    bindings.missing();
                    """);
        }
    }

    private static void addTeamRoot(Path scripts) throws IOException {
        Path root = scripts.getParent().resolve("team/node_modules/@types/sample");
        Files.createDirectories(root);
        Files.writeString(root.resolve("index.d.ts"), "declare const teamToken: 'team';\n");
    }
}
