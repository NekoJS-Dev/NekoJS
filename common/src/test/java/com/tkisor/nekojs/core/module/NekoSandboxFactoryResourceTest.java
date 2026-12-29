package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.OwnedPlugin;
import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.NekoPluginRuntime;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.plugin.ScriptModulesPoint;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Engine;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoSandboxFactoryResourceTest {
    @Test
    void failedNodeInstallerClosesPartialRuntimeAndSandboxResources() throws Exception {
        TestPlatformInit.ensureInitialized();
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        SourceMapRegistry sourceMaps = new SourceMapRegistry(paths.root());
        NekoEsmVirtualModuleRegistry virtualModules = new NekoEsmVirtualModuleRegistry(paths.root());
        var runtime = NekoPluginRuntime.bootstrapOwned(
                List.of(owned(new BrokenScriptModulePlugin()), owned(new NekoCommonBuiltinPlugin())),
                new ScriptPropertyRegistry.Impl());
        NekoModulePipelineCache owner = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, config),
                sourceMaps, virtualModules, NekoTrustContext.local(), runtime.moduleCatalog());
        NekoModulePipelineCache session = owner.openSession();
        DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
        // Each plugin fixture installs its own type adapters. Graal requires identical
        // host access for every context of an engine.
        try (var engine = Engine.create("js")) {
            var factory = new NekoSandboxFactory(new NekoCoreContext(engine, config, ClassFilter.INSTANCE, tracker),
                    paths, runtime, owner);
            var failure = assertThrows(RuntimeException.class, () -> factory.build(ScriptType.SERVER, session),
                    "a plugin evaluation failure must fail sandbox construction");
            assertTrue(failure.getMessage().contains("forced sandbox build failure"), failure::getMessage);
            assertEquals(0, session.preparationObserverCount(),
                    "a failed build must unregister the partial module-host observer");
        } finally {
            session.closeSession();
            owner.close();
            NekoModuleTestFixtures.restoreBundledPlugins();
        }
    }

    @Test
    void deferredAndEagerImportsShareOneModuleUnderDefaultHostAccess(@TempDir Path gameDir) throws Exception {
        TestPlatformInit.ensureInitialized();
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        paths.initFolders();
        Files.writeString(paths.testScripts().resolve("counter.ts"), """
                globalThis.runs = (globalThis.runs ?? 0) + 1
                class Counter { accessor value: number = 5 }
                export default new Counter()
                """);
        Path lazy = Files.writeString(paths.testScripts().resolve("lazy.ts"), """
                import defer * as counter from './counter.js'
                export const before = globalThis.runs ?? 0
                export function increment() { return ++counter.default.value }
                """);
        Path eager = Files.writeString(paths.testScripts().resolve("eager.ts"), """
                import counter from './counter.ts'
                export const current = counter.value
                export const runs = globalThis.runs
                """);
        SandboxConfig config = SandboxConfig.defaultConfig();
        var runtime = NekoPluginRuntime.bootstrapOwned(List.of(owned(new NekoCommonBuiltinPlugin())),
                new ScriptPropertyRegistry.Impl());
        try (var engine = Engine.create("js");
             var owner = new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilersPoint.createBundledRegistry(), config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local(), runtime.moduleCatalog());
             var session = owner.openSession()) {
            var factory = new NekoSandboxFactory(new NekoCoreContext(engine, config,
                    ClassFilter.INSTANCE, new DefaultErrorTracker(paths, config)), paths, runtime, owner);
            var sandbox = factory.build(ScriptType.TEST, session);
            try (var out = sandbox.outStream(); var err = sandbox.errStream();
                 var context = sandbox.context(); var node = sandbox.nodeRuntime()) {
                NekoScriptModuleLoaderHost host = context.getBindings("js")
                        .getMember("__nekoScriptModuleLoaderHost").asHostObject();
                Value deferred = (Value) host.loadEntry(lazy.toString());
                assertEquals(0, deferred.getMember("before").asInt());
                assertEquals(6, deferred.invokeMember("increment").asInt());
                Value loaded = (Value) host.loadEntry(eager.toString());
                assertEquals(6, loaded.getMember("current").asInt());
                assertEquals(1, loaded.getMember("runs").asInt());
                assertThrows(IOException.class, () -> host.deferredNamespace("../counter.ts"));
            }
        } finally {
            NekoModuleTestFixtures.restoreBundledPlugins();
        }
    }

    private static OwnedPlugin owned(NekoJSPlugin plugin) {
        return new OwnedPlugin(new PluginIdentity("legacy:" + plugin.getClass().getName(),
                plugin.getClass().getName(),
                URI.create("legacy:" + plugin.getClass().getName())), plugin);
    }

    private static final class BrokenScriptModulePlugin implements ScriptModulesPoint.Contributor {
        @Override
        public void registerScriptModules(ScriptModuleRegistrar registry) {
            registry.register(ScriptModule.builder("broken:installer")
                    .source("broken.js", "throw new Error('forced sandbox build failure');")
                    .format(ScriptModule.Format.COMMON_JS).build());
        }
    }
}
