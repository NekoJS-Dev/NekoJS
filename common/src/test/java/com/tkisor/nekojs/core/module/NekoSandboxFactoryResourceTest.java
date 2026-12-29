package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.plugin.OwnedPlugin;
import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.NekoSharedEngine;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.plugin.NekoPluginRuntime;
import com.tkisor.nekojs.core.plugin.ScriptModulesPoint;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.Test;
import java.util.List;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.api.module.ScriptModule;
import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
        NekoSandboxFactory factory = new NekoSandboxFactory(
                new NekoCoreContext(NekoSharedEngine.get(), config, ClassFilter.INSTANCE, tracker),
                paths, runtime, owner);

        try {
            assertThrows(RuntimeException.class, () -> factory.build(ScriptType.SERVER, session),
                    "a plugin evaluation failure must fail sandbox construction");
            assertEquals(0, session.preparationObserverCount(),
                    "a failed build must unregister the partial module-host observer");
        } finally {
            session.closeSession();
            owner.close();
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
