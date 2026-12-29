package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.probe.backend.typescript.TypeScriptProbeBackend;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.AbstractMap;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.probe.events.Snippet;

import static org.junit.jupiter.api.Assertions.*;

/// Checks that [TypeScriptProbeBackend#contributeEditorConfig] resolves aliases relative to
/// each project's configuration file.
class TypeScriptProbeBackendEditorConfigTest {

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void contribute_pointsAllAliasesAtTypescriptOutput(@TempDir Path temp) throws Exception {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(temp);
        Path tsOut = temp.resolve(".neko_probe/typescript");
        Files.createDirectories(tsOut);
        ProbeContext ctx = new ProbeContext.Of(emptySnapshot(), List.of(),
                new ProbeConfig(true, ".neko_probe",
                        new ProbeConfig.ScanConfig(List.of(), List.of(), List.of(), List.of(), 5, "SMART")),
                paths, "typescript", tsOut, null);

        Recording rec = new Recording();
        new TypeScriptProbeBackend().contributeEditorConfig(rec, ctx);

        // Four runtime projects, one Probe project, and one isolated declaration project.
        assertEquals(6, rec.jsCalls.size(), "should contribute to runtime, Probe, and MixinJS projects");

        var serverCall = rec.jsCalls.stream()
                .filter(e -> posix(e.getKey()).endsWith("server_scripts/jsconfig.json"))
                .findFirst().orElseThrow(() -> new AssertionError("server_scripts contribution missing"));
        Map<String, List<String>> aliases = serverCall.getValue();

        assertEquals(List.of("../../.neko_probe/typescript/@package/*"), aliases.get("java:*"),
                "java:* must point at typescript/ output (stale fix)");
        assertEquals(List.of("../../.neko_probe/typescript/@side-only/server"), aliases.get("@side-only/server"));
        assertEquals(List.of("../../.neko_probe/typescript/@side-only/server/*"), aliases.get("@side-only/server/*"));
        assertEquals(List.of("../../.neko_probe/typescript/@special"), aliases.get("@special"));
        assertEquals(List.of("../../.neko_probe/typescript/@special/*"), aliases.get("@special/*"));
        assertNull(aliases.get("@side-only/client"), "must not inject other env's side-only");

        // Completion requires the project to include its own scripts alongside generated declarations.
        var serverIncludeCall = rec.includeCalls.stream()
                .filter(e -> posix(e.getKey()).endsWith("server_scripts/jsconfig.json"))
                .findFirst().orElseThrow(() -> new AssertionError("server_scripts include contribution missing"));
        assertEquals(List.of(
                "./**/*.js", "./**/*.mjs", "./**/*.cjs",
                "./**/*.ts", "./**/*.mts", "./**/*.cts", "./**/*.jsx", "./**/*.tsx",
                "../../.neko_probe/typescript/@package/**/*.d.ts",
                "../../.neko_probe/typescript/@manual/**/*.d.ts",
                "../../.neko_probe/typescript/@side-only/server/**/*.d.ts",
                "../../.neko_probe/typescript/@nekojs/managed/server/**/*.d.ts"), serverIncludeCall.getValue(),
                "server_scripts include must cover script files and typescript/ output");

        var serverTypeRootCall = rec.typeRootCalls.stream()
                .filter(e -> posix(e.getKey()).endsWith("server_scripts/jsconfig.json"))
                .findFirst().orElseThrow(() -> new AssertionError("server_scripts typeRoots contribution missing"));
        assertEquals(List.of("../../.neko_probe/typescript/@package", "../node_modules/@types"),
                serverTypeRootCall.getValue());

        assertEquals(6, rec.includeCalls.size(), "includes cover runtime, Probe and declaration projects");
        assertEquals(5, rec.typeRootCalls.size(), "typeRoots cover runtime and declaration projects");
        var mixinAliases = rec.jsCalls.stream()
                .filter(e -> posix(e.getKey()).endsWith("mixins/jsconfig.json")).findFirst().orElseThrow().getValue();
        assertEquals(Map.of("nekojs/mixin", List.of("../../.neko_probe/typescript/@mixin/index.d.ts")), mixinAliases);
        var mixinIncludes = rec.includeCalls.stream()
                .filter(e -> posix(e.getKey()).endsWith("mixins/jsconfig.json")).findFirst().orElseThrow().getValue();
        assertEquals(List.of("./**/*.js", "./**/*.mjs", "./**/*.cjs", "./**/*.ts",
                "../../.neko_probe/typescript/@mixin/**/*.d.ts"), mixinIncludes);
        assertFalse(aliases.containsKey("nekojs/mixin"), "declaration module must not leak into runtime scripts");
        assertTrue(serverIncludeCall.getValue().stream().noneMatch(value -> value.contains("@mixin")));

        // Without baseUrl, aliases must remain relative to the probe project.
        var probeCall = rec.jsCalls.stream()
                .filter(e -> posix(e.getKey()).endsWith(".neko_probe/jsconfig.json"))
                .findFirst().orElseThrow();
        Map<String, List<String>> probeAliases = probeCall.getValue();
        assertEquals(List.of("./typescript/@package/*"), probeAliases.get("java:*"));
        assertEquals(List.of("./typescript/**/*.d.ts"), rec.includeCalls.stream()
                .filter(e -> e.getKey().equals(probeCall.getKey())).findFirst().orElseThrow().getValue());
        // Unlike a runtime project, the probe project includes all sides.
        assertNotNull(probeAliases.get("@side-only/server"));
        assertNotNull(probeAliases.get("@side-only/client"));
    }

    @Test
    void mixinProjectMergePreservesUserSettingsAndResetOwnsOnlyConfig(@TempDir Path temp) throws Exception {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(temp);
        Path directory = paths.root().resolve("mixins");
        Files.createDirectories(directory);
        Path config = directory.resolve("jsconfig.json");
        Path source = directory.resolve("user.mixin.js");
        Files.writeString(source, "// User declaration\n");
        Files.writeString(config, """
                {"compilerOptions":{"checkJs":true,"paths":{"user/*":["./custom/*"]}},
                 "include":["./custom.d.ts","../../.neko_probe/stale.d.ts"]}
                """);
        var ctx = new ProbeContext.Of(emptySnapshot(), List.of(),
                new ProbeConfig(true, ".neko_probe", new ProbeConfig.ScanConfig(List.of(), List.of(), List.of(), List.of(), 5, "SMART")),
                paths, "typescript", temp.resolve(".neko_probe/typescript"), null);
        var backend = new TypeScriptProbeBackend();
        var contributor = new FileEditorConfigContributor();
        backend.contributeEditorConfig(contributor, ctx);
        String first = Files.readString(config);
        backend.contributeEditorConfig(contributor, ctx);
        assertEquals(first, Files.readString(config), "editor merge must be idempotent");
        var json = JsonParser.parseString(first).getAsJsonObject();
        var options = json.getAsJsonObject("compilerOptions");
        assertTrue(options.get("checkJs").getAsBoolean());
        assertTrue(options.getAsJsonObject("paths").has("user/*"));
        assertTrue(options.getAsJsonObject("paths").has("nekojs/mixin"));
        assertFalse(options.getAsJsonObject("paths").has("java:*"));
        assertTrue(first.contains("./custom.d.ts"));
        assertFalse(first.contains("stale.d.ts"));
        backend.resetEditorConfig(paths);
        assertFalse(Files.exists(config));
        assertTrue(Files.exists(source));
    }

    private static String posix(Path p) {
        return p.toString().replace('\\', '/');
    }

    private static NekoScriptCatalogSnapshot emptySnapshot() {
        return new NekoScriptCatalogSnapshot(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, Map.of());
    }

    /** Recording contributor: captures every merge call and never touches disk. */
    static final class Recording implements EditorConfigContributor {
        final List<Map.Entry<Path, Map<String, List<String>>>> jsCalls = new ArrayList<>();
        final List<Map.Entry<Path, List<String>>> includeCalls = new ArrayList<>();
        final List<Map.Entry<Path, List<String>>> typeRootCalls = new ArrayList<>();
        final List<Map.Entry<Path, List<String>>> pyCalls = new ArrayList<>();

        @Override
        public void mergeJsConfigPaths(Path file, Map<String, List<String>> aliases) {
            jsCalls.add(new AbstractMap.SimpleEntry<>(file, aliases));
        }

        @Override
        public void mergeJsConfigIncludes(Path file, List<String> includeGlobs) {
            includeCalls.add(new AbstractMap.SimpleEntry<>(file, includeGlobs));
        }

        @Override
        public void mergeJsConfigTypeRoots(Path file, List<String> typeRoots) {
            typeRootCalls.add(new AbstractMap.SimpleEntry<>(file, typeRoots));
        }

        @Override
        public void mergePyrightExtraPaths(Path file, List<String> extraPaths) {
            pyCalls.add(new AbstractMap.SimpleEntry<>(file, extraPaths));
        }

        @Override
        public void mergeVscodeSnippets(Path file, List<Snippet> snippets) {
            // This editor-config test has no snippets; no-op
        }
    }
}
