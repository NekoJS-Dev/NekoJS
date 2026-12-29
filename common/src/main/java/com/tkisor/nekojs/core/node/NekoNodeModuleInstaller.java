package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.ErrorTracker;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoModuleResolver;
import com.tkisor.nekojs.core.module.NekoScriptModuleLoaderHost;
import com.tkisor.nekojs.core.module.ScriptModuleInstaller;
import graal.graalvm.polyglot.Context;

/// Installs context-local host services and all sources contributed through the script module point.
public final class NekoNodeModuleInstaller {
    private NekoNodeModuleInstaller() {}

    public static NekoNodeRuntime install(Context context, ScriptType scriptType, NekoJSPaths paths,
                                          ErrorTracker errorTracker, SandboxConfig sandboxConfig,
                                          NekoModulePipelineCache preparationCache) {
        NekoScriptModuleLoaderHost moduleLoaderHost = null;
        NekoNodeRuntime runtime = null;
        try {
            var resolver = new NekoModuleResolver(paths.gameDir(), paths.root(), paths.nodeModules(),
                    preparationCache.filePolicy(), preparationCache.moduleCatalog());
            moduleLoaderHost = new NekoScriptModuleLoaderHost(context, resolver, preparationCache);
            runtime = new NekoNodeRuntime(scriptType, moduleLoaderHost, errorTracker, sandboxConfig);
            context.getBindings("js").putMember("__nekoNodeRuntime", runtime);
            context.getBindings("js").putMember("__nekoScriptModuleLoaderHost", moduleLoaderHost);
            ScriptModuleInstaller.install(context, moduleLoaderHost, preparationCache);
            return runtime;
        } catch (Throwable failure) {
            if (runtime != null) {
                try {
                    runtime.close();
                } catch (Throwable cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            } else if (moduleLoaderHost != null) {
                moduleLoaderHost.close();
            }
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error errorFailure) throw errorFailure;
            throw new IllegalStateException("Failed to install NekoJS Node runtime", failure);
        }
    }
}
