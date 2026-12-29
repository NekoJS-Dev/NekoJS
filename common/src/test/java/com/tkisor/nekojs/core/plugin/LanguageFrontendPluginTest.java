package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.core.config.EngineConfigException;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModuleError;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoPreparedModule;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.preflight.ScriptPreflightCatalog;
import com.tkisor.nekojs.probe.backend.python.PythonModuleDeclarations;
import com.tkisor.nekojs.probe.backend.typescript.TypeScriptModuleDeclarations;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/// Loads a real external addon JAR through the production plugin hooks.
class LanguageFrontendPluginTest {
    @TempDir Path game;

    @BeforeAll static void initialize() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void configuredJsxUsesTheExternalJarWithoutChangingTsOrTsx() throws Exception {
        try (var ignored = new ExternalAddonFixture.ManagerEntriesSnapshot();
             var loader = ExternalAddonFixture.openJarLoader()) {
            ExternalAddonFixture.registerDiscovered(ExternalAddonFixture.scanAnnotatedPluginClasses(loader));
            var addon = NekoJSBasePluginManager.getPlugins().stream()
                    .filter(plugin -> plugin.getClass().getName().equals(ExternalAddonFixture.MAIN_PLUGIN))
                    .findFirst().orElseThrow();
            var paths = NekoJSPaths.fromGameDir(game);
            Files.createDirectories(paths.engineConfig().getParent());
            Files.createDirectories(paths.serverScripts());
            var configPath = Files.writeString(paths.engineConfig(), """
                    jsxAutomaticRuntime = true
                    [languagePipelines.".jsx"]
                    frontend = "exampleaddon:jsx"
                    """);
            var config = new SandboxConfigLoader().load(configPath);
            for (boolean addonFirst : List.of(true, false)) {
                List<NekoJSPlugin> plugins = addonFirst
                        ? List.of(addon, new NekoCommonBuiltinPlugin(), new PythonTranspilerPlugin())
                        : List.of(new NekoCommonBuiltinPlugin(), new PythonTranspilerPlugin(), addon);
                var runtime = NekoPluginBootstrap.bootstrap(plugins, new ScriptPropertyRegistry.Impl());
                verifyContributedModule(runtime, loader);
                var compilers = runtime.scriptCompilers();
                var checks = runtime.extensionProduct(ScriptPreflightsPoint.ID, ScriptPreflightCatalog.class);
                var defaults = LanguagePipelineSelection.resolve(configPath, SandboxConfig.defaultConfig(), compilers, checks);
                assertEquals("nekojs:jsx", defaults.frontend(".jsx").frontend().id());
                var selection = LanguagePipelineSelection.resolve(configPath, config, compilers, checks);
                assertEquals("nekojs:typescript", selection.frontend(".ts").frontend().id());
                assertEquals("nekojs:tsx", selection.frontend(".tsx").frontend().id());
                var selected = selection.frontend("JSX");
                assertSame(loader, selected.compiler().getClass().getClassLoader());
                assertEquals("exampleaddon:jsx", selected.frontend().id());
                assertTrue(selected.reusable());
                assertTrue(selected.frontend().semantics().capabilities().contains(FrontendSemantics.TYPESCRIPT_AUTHORING));
                assertTrue(selected.compileResource(Path.of("view.jsx"), "<view/>", CompileOptions.Purpose.BUILTIN_UI)
                        .contains("AUTOMATIC/true/BUILTIN_UI/false"));

                var file = Files.writeString(paths.serverScripts().resolve("entry.jsx"), "// user\n<warn/>");
                var errors = new ArrayList<ScriptBindingSchema.Diagnostic>();
                var view = new ScriptBindingSchema.View(Map.of(), Set.of("globalThis"), errors::add);
                var maps = new SourceMapRegistry(paths.root());
                try (var owner = new NekoModulePipelineCache(new NekoModulePipeline(selection),
                        maps, new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local());
                     var context = Context.create("js")) {
                    NekoPreparedModule prepared;
                    try (var session = owner.openSession(ScriptType.SERVER, view)) {
                        prepared = session.prepare(file);
                        context.eval("js", prepared.code());
                        assertEquals("AUTOMATIC/true/USER_MODULE/true",
                                context.getBindings("js").getMember("addonView").asString());
                        assertEquals(2, maps.artifactPositions(file, prepared.sourceMap()).map(1, 1).line);
                        assertEquals(1, errors.size());
                        var diagnostic = ((NekoEsmLinkException) errors.getFirst().throwable()).diagnostic();
                        assertEquals(2, diagnostic.line());
                        assertEquals(1, diagnostic.column());
                        assertTrue(diagnostic.message().contains("ADDON-001"));
                        assertTrue(diagnostic.message().contains("exampleaddon:jsx@7"));
                        var ts = session.prepare(Files.writeString(paths.serverScripts().resolve("logic.ts"),
                                "const value: number = 42;"));
                        assertFalse(ts.code().contains(": number"));
                        var tsx = session.prepare(Files.writeString(paths.serverScripts().resolve("view.tsx"),
                                "export const view: unknown = <div/>;"));
                        assertTrue(tsx.code().contains("nekojs/jsx-runtime"), tsx.code());
                    }
                    errors.clear();
                    try (var next = owner.openSession(ScriptType.SERVER, view)) {
                        assertSame(prepared, next.prepare(file));
                        assertEquals(1, errors.size(), "A reused artifact must report findings to the new owner");
                        Files.writeString(file, "// user\n   <broken");
                        var failure = assertThrows(NekoModuleError.class, () -> next.prepare(file));
                        assertEquals(2, failure.sourceLine());
                        assertEquals(4, failure.sourceColumn());
                    }
                }
                var bad = new SandboxConfigLoader().load(Files.writeString(game.resolve("invalid.toml"), """
                        [languagePipelines.".ts"]
                        frontend = "exampleaddon:jsx"
                        """), false);
                var failure = assertThrows(EngineConfigException.class,
                        () -> LanguagePipelineSelection.resolve(configPath, bad, compilers, checks));
                assertTrue(failure.getMessage().contains("exampleaddon:jsx"));
                assertTrue(failure.getMessage().contains("nekojs:typescript"));
                var missing = new SandboxConfigLoader().load(Files.writeString(game.resolve("missing.toml"), """
                        [languagePipelines.".jsx"]
                        frontend = "missing:jsx"
                        """), false);
                var rejected = assertThrows(EngineConfigException.class,
                        () -> LanguagePipelineSelection.resolve(configPath, missing, compilers, checks));
                assertTrue(rejected.getMessage().contains("NEKO-1027"));
                assertTrue(rejected.getMessage().contains("missing:jsx"));
                assertTrue(rejected.getMessage().contains("[exampleaddon:jsx, nekojs:jsx]"));
            }
        }
    }
    private static void verifyContributedModule(NekoPluginRuntime runtime, ClassLoader loader) {
        var catalog = runtime.moduleCatalog();
        var binding = catalog.module("exampleaddon:tags");
        assertSame(loader, binding.capture().compiler().getClass().getClassLoader());
        assertSame(binding, catalog.module("exampleaddon-tags"));
        var contract = catalog.index().resolve("exampleaddon-tags").orElseThrow();
        assertTrue(runtime.scriptModules().contains(contract));
        assertEquals("exampleaddon:jsx", contract.frontend());
        assertEquals("exampleaddon/tags.jsx", contract.filename());
        assertEquals(ModuleType.Primitive.STRING, catalog.index().find(contract.id(), "badge").orElseThrow());
        var options = CompileOptions.builtin(CompileOptions.Purpose.SCRIPT_MODULE).withModules(catalog.index());
        assertEquals("export const badge = 'badge';", binding.compile(options));
        var declarations = TypeScriptModuleDeclarations.render(List.of(contract));
        assertTrue(declarations.contains("badge: string"), declarations);
        assertTrue(declarations.contains("exampleaddon-tags"), declarations);
        var stubs = PythonModuleDeclarations.render(List.of(contract));
        assertTrue(stubs.get("nekojs/modules/exampleaddon/tags/__init__.pyi").contains("badge: str"));
    }
}
