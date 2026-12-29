package com.tkisor.nekojs.testfixture;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.OwnedPlugin;
import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.NekoPluginRuntime;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

import java.net.URI;
import java.util.List;

/** Explicit cache fixtures for tests that assemble execution objects directly. */
public final class NekoModuleTestFixtures {
    private NekoModuleTestFixtures() {}

    /// Restore file discovery after a test publishes a partial runtime without core plugins.
    public static void restoreBundledPlugins() {
        var plugins = List.<NekoJSPlugin>of(new NekoCommonBuiltinPlugin(), new PythonTranspilerPlugin());
        var owned = plugins.stream().map(plugin -> new OwnedPlugin(
                new PluginIdentity("nekojs", plugin.getClass().getName(), URI.create("file:///test-nekojs.jar")),
                plugin)).toList();
        NekoPluginRuntime.bootstrapOwned(owned, new ScriptPropertyRegistry.Impl());
    }

    public static NekoModulePipelineCache newCache(NekoJSPaths paths,
                                                    ScriptCompilerRegistry compilers,
                                                    SandboxConfig config) {
        return new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
    }
}
