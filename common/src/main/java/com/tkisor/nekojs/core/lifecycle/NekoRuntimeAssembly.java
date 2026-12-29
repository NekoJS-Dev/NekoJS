package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.ScriptErrorReporter;
import com.tkisor.nekojs.api.plugin.BootstrapRollback;
import com.tkisor.nekojs.api.plugin.NekoRuntimeAccess;
import com.tkisor.nekojs.api.plugin.OwnedPlugin;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.NekoSharedEngine;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.ErrorTrackerReporter;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.log.NekoJSLoggers;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoRuntimeTrustContext;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.plugin.NekoPluginRuntime;
import com.tkisor.nekojs.core.plugin.ProbeBackendsPoint;
import com.tkisor.nekojs.core.plugin.ScriptPreflightsPoint;
import com.tkisor.nekojs.core.preflight.ScriptPreflightCatalog;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.probe.ProbeBackendSelector;
import com.tkisor.nekojs.probe.ProbeCoordinator;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

import java.util.List;
import java.util.function.Consumer;

/// Assembles a runtime for either NeoForge or Fabric. [NekoRuntimeAccess#get()] dispatches
/// `fireInit` before loader-specific [PluginWiring] and `fireInitStartup` after startup scripts load.
public final class NekoRuntimeAssembly {

    private NekoRuntimeAssembly() {}

    /// The loader takes ownership of the [NekoRuntimeRoot] lifecycle when assembly returns.
    public record Assembled(NekoRuntimeRoot root) {}

    /// Wires loader events once after plugin initialization and before engine assembly.
    @FunctionalInterface
    public interface PluginWiring {
        void wire(NekoPluginRuntime pluginRuntime);
    }

    /// Loader discovery supplies the plugins. Prepare the workspace with the resolved frontends
    /// before initializing plugins, installing callbacks or loading startup scripts.
    public static Assembled assemble(
            ScriptEventBridge eventBridge,
            ScriptPropertyRegistry scriptProperties,
            List<OwnedPlugin> ownedPlugins,
            Consumer<LanguagePipelineSelection> prepareWorkspace,
            PluginWiring pluginWiring) {
        return assemble(eventBridge, scriptProperties, ownedPlugins, prepareWorkspace, pluginWiring, NekoRuntimeTrustContext.local());
    }

    /// An authorized remote pack carries its trust context only through module preparation.
    public static Assembled assemble(
            ScriptEventBridge eventBridge,
            ScriptPropertyRegistry scriptProperties,
            List<OwnedPlugin> ownedPlugins,
            Consumer<LanguagePipelineSelection> prepareWorkspace,
            PluginWiring pluginWiring,
            NekoTrustContext trustContext) {
        if (trustContext == null) {
            throw new NullPointerException("trustContext");
        }
        return BootstrapRollback.run(() -> assembleRuntime(
                eventBridge, scriptProperties, ownedPlugins, prepareWorkspace, pluginWiring, trustContext));
    }

    private static Assembled assembleRuntime(ScriptEventBridge eventBridge, ScriptPropertyRegistry scriptProperties,
                                            List<OwnedPlugin> ownedPlugins,
                                            Consumer<LanguagePipelineSelection> prepareWorkspace,
                                            PluginWiring pluginWiring, NekoTrustContext trustContext) {
        var previousConfig = ClassFilter.INSTANCE.config();
        var settings = ClassFilter.loadEngineSettings(NekoJSPaths.get());
        BootstrapRollback.onFailure(() -> {
            if (ClassFilter.INSTANCE.config() == settings.config()) ClassFilter.INSTANCE.updateConfig(previousConfig);
        });
        NekoPluginRuntime pluginRuntime = NekoPluginRuntime.bootstrapOwned(ownedPlugins, scriptProperties);
        SandboxConfig sandboxConfig = settings.config();
        var checks = pluginRuntime.extensionProduct(ScriptPreflightsPoint.ID, ScriptPreflightCatalog.class);
        var pipelines = LanguagePipelineSelection.resolve(settings.path(), sandboxConfig, pluginRuntime.scriptCompilers(), checks);
        var probeRegistry = pluginRuntime.extensionProduct(ProbeBackendsPoint.ID, ProbeBackendRegistry.class);
        var probeBackends = ProbeBackendSelector.resolve(settings.path(), sandboxConfig, pipelines.configuredFrontends(), probeRegistry);
        if (probeBackends.hasEngineReferences()) {
            probeBackends.validateConfiguredOutputs(settings.path(), NekoJSPaths.get(), ProbeCoordinator.config());
        }
        prepareWorkspace.accept(pipelines);
        // A second occurrence of this marker after reload signals a repeated bootstrap.
        NekoJSLoggers.get("NekoJS").info("NekoJS plugin runtime bootstrapped once (assembly)");
        NekoRuntimeAccess.get().fireInit();
        pluginWiring.wire(pluginRuntime);

        // Security warning handlers read the same filter instance.
        ClassFilter classFilter = ClassFilter.INSTANCE;
        SourceMapRegistry sourceMaps = new SourceMapRegistry(NekoJSPaths.get().root());
        NekoEsmVirtualModuleRegistry virtualModules = new NekoEsmVirtualModuleRegistry(NekoJSPaths.get().root());
        var errorTracker = new DefaultErrorTracker(NekoJSPaths.get(), sandboxConfig, sourceMaps, virtualModules);
        ScriptErrorReporter.set(new ErrorTrackerReporter(errorTracker));
        NekoCoreContext core = new NekoCoreContext(
                NekoSharedEngine.get(),
                sandboxConfig,
                classFilter,
                errorTracker
        );
        // The sandbox shares the root's preparation cache. Closing the root releases it.
        NekoModulePipelineCache modulePreparationCache = new NekoModulePipelineCache(
                new NekoModulePipeline(pipelines),
                sourceMaps, virtualModules, trustContext, pluginRuntime.moduleCatalog());
        // Until root construction completes, the assembly owns the preparation cache.
        BootstrapRollback.onFailure(modulePreparationCache::close);
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(core, NekoJSPaths.get(), pluginRuntime, modulePreparationCache);
        NekoRuntimeRoot root = new NekoRuntimeRoot(
                core,
                pluginRuntime,
                eventBridge,
                scriptProperties,
                sandboxFactory,
                modulePreparationCache,
                trustContext,
                probeBackends
        );

        BootstrapRollback.onFailure(root::close);
        ScriptPackRegistry.get().discoverLoadedModPacks();
        for (ScriptType type : ScriptType.all()) {
            var manager = root.createScriptManager(type);
            if (ScriptType.autoLoadTypes().contains(type)) manager.discoverScripts();
        }
        root.load(ScriptType.STARTUP);
        NekoRuntimeAccess.get().fireInitStartup();
        root.initializeAuthoring();
        return new Assembled(root);
    }
}
