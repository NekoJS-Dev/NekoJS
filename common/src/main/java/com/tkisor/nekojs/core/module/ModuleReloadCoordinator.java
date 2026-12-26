package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.core.module.esm.NekoEsmLinkCache;
import com.tkisor.nekojs.core.module.esm.NekoEsmModuleRecordCache;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/// Invalidates module caches by revision so reloaded modules do not reuse stale entries.
/// [NekoScriptModuleLoaderHost] invalidates prepared modules and source maps by path.
/// If re-execution fails, the error refers to the new source; this coordinator does
/// not restore old listeners or timers.
public final class ModuleReloadCoordinator {
    private final Map<String, ModuleState> moduleCache;
    private final NekoEsmModuleRecordCache esmRecordCache;
    private final NekoEsmLinkCache esmLinkCache;
    private final Map<String, Long> moduleRevisions;
    private final NekoModuleDependencyGraph dependencyGraph;
    private final NekoEsmVirtualModuleRegistry virtualModules;

    public ModuleReloadCoordinator(
            Map<String, ModuleState> moduleCache,
            NekoEsmModuleRecordCache esmRecordCache,
            NekoEsmLinkCache esmLinkCache,
            Map<String, Long> moduleRevisions,
            NekoModuleDependencyGraph dependencyGraph,
            NekoModulePipelineCache preparationCache
    ) {
        this.moduleCache = moduleCache;
        this.esmRecordCache = esmRecordCache;
        this.esmLinkCache = esmLinkCache;
        this.moduleRevisions = moduleRevisions;
        this.dependencyGraph = dependencyGraph;
        this.virtualModules = preparationCache.virtualModules();
    }

    /**
     * Clears per-Context state for this host. Runtime-owned registries for prepared modules,
     * source maps, and virtual modules are partitioned and cleared by {@link NekoScriptModuleLoaderHost}
     * according to their {@link ScriptType}.
     */
    public void clearAll() {
        moduleCache.clear();
        esmRecordCache.clear();
        esmLinkCache.clear();
        moduleRevisions.clear();
        dependencyGraph.clear();
    }

    /** Clears runtime caches, similar to {@link #clearAll()}, but retains the dependency graph. */
    public void clearRuntimeCache() {
        moduleCache.clear();
        esmRecordCache.clear();
        esmLinkCache.clear();
        moduleRevisions.clear();
    }

    /// Invalidating cached code must retain the importers of each module. The loader
    /// replaces a module's outgoing dependencies when it evaluates that module again.
    public void invalidateModules(List<String> moduleIds) {
        for (String moduleId : moduleIds) {
            bumpRevision(moduleId);
            moduleCache.remove(moduleId);
            esmRecordCache.removeAll(moduleId);
            esmLinkCache.removeAll(moduleId);
            virtualModules.invalidate(moduleId);
        }
    }

    public long bumpRevision(String moduleId) {
        return moduleRevisions.merge(moduleId, 1L, Long::sum);
    }

    public long revision(String moduleId) {
        return moduleRevisions.getOrDefault(moduleId, 0L);
    }

}
