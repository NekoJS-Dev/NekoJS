package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.ScriptEvents;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.lifecycle.ReloadProgressTracker;
import com.tkisor.nekojs.core.node.NekoNodeRuntime;
import com.tkisor.nekojs.core.state.GlobalStateException;
import com.tkisor.nekojs.script.ScriptManager.RuntimeEnvironment;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/// The manager serializes reloads under its monitor and lifecycle permit and owns candidate publication and cleanup.
final class ScriptReloadCoordinator {
    private final ScriptManager manager;
    private final ScriptType scriptType;
    private final NekoJSPaths paths;
    private final List<CandidateDomainCollector> domainCollectors;
    private boolean warnedStartupReloadNonTransactional;

    ScriptReloadCoordinator(ScriptManager manager, NekoJSPaths paths, List<CandidateDomainCollector> domainCollectors) {
        this.manager = manager;
        this.scriptType = manager.scriptType;
        this.paths = paths;
        // Registrations made after manager construction must be visible to the next reload.
        this.domainCollectors = domainCollectors;
    }

    void load() {
        boolean progressOwned = ReloadProgressTracker.begin(scriptType.name, 1);
        boolean success = false;
        try {
            manager.pluginRuntime.fireBeforeScriptsLoaded(scriptType);
            try {
                manager.loadActiveScripts();
                if (scriptType == ScriptType.STARTUP) {
                    manager.flushReadyNodeTimers();
                    ScriptEvents.post(manager.scriptEventBridge.scriptEventRegistrar());
                    manager.flushReadyNodeTimers();
                }
            } finally {
                manager.pluginRuntime.fireAfterScriptsLoaded(scriptType);
            }
            step("scripts executed");
            success = true;
        } finally {
            // A nested STARTUP load leaves completion to its enclosing reload.
            if (progressOwned) ReloadProgressTracker.finish(scriptType.name, success);
        }
    }

    void reload() {
        reload(failure -> { throw failure; });
    }

    void reload(Consumer<RuntimeException> onCleanupFailure) {
        if (scriptType != ScriptType.STARTUP) {
            reloadTransactional(onCleanupFailure);
            return;
        }
        ReloadProgressTracker.begin(scriptType.name, 3);
        boolean success = false;
        try {
            ScriptTypeEnv.logger(scriptType).info("Reloading {} scripts", scriptType.name());
            if (!warnedStartupReloadNonTransactional) {
                warnedStartupReloadNonTransactional = true;
                ScriptTypeEnv.logger(scriptType).warn(
                        "[NEKO-1006] {} script reloads are not transactional. If a script fails, "
                                + "item, block, and entity registrations cannot be rolled back.",
                        scriptType.name());
            }
            manager.resetEnvironment();
            step("environment reset");
            manager.discoverScripts();
            step("scripts discovered");
            manager.loadScripts();
            step("scripts executed");
            success = true;
            ScriptTypeEnv.logger(scriptType).info("Finished reloading {} scripts", scriptType.name());
        } finally {
            ReloadProgressTracker.finish(scriptType.name, success);
        }
    }

    /// A failed candidate must leave the active generation and its shared bindings intact.
    private void reloadTransactional(Consumer<RuntimeException> onCleanupFailure) {
        ReloadProgressTracker.begin(scriptType.name, 7);
        boolean success = false;
        long generation = manager.generationId() + 1;
        RuntimeEnvironment previous = manager.runtimeSnapshot();
        RuntimeEnvironment candidate = null;
        try {
            ScriptTypeEnv.logger(scriptType).info("Reloading {} scripts", scriptType.name());
            try {
                candidate = manager.createCandidateEnvironment(generation);
            } catch (Throwable failure) {
                throw manager.reloadFailure(generation, ReloadPhase.PREPARATION, null, "candidate-context", failure);
            }
            step("candidate environment created");
            try {
                manager.installCandidateBindings(candidate);
            } catch (Throwable failure) {
                throw manager.reloadFailure(generation, ReloadPhase.BINDING, null, "binding-install", failure);
            }
            step("candidate bindings installed");
            List<ScriptContainer> scripts = executeCandidate(generation, candidate);
            prepareListeners(generation, scripts);
            collectDomains(generation, candidate);
            try {
                candidate.globals().preflightJoint();
            } catch (GlobalStateException failure) {
                throw manager.reloadFailure(generation, ReloadPhase.STATE_PLAN, null, failure.domain(), failure);
            } catch (Throwable failure) {
                throw manager.reloadFailure(generation, ReloadPhase.STATE_PLAN, null, "state-plan-unknown", failure);
            }
            step("candidate state plan validated");
            if (manager.lifecycle.isStopping()) {
                throw manager.reloadFailure(generation, ReloadPhase.COMMIT, null, "close-preempted",
                        new IllegalStateException(scriptType.name() + " reload preempted by close before commit"));
            }
            manager.commitGeneration(generation, candidate, scripts, previous);
            step("committed");
            success = true;
            // The candidate owns routing now. Old scope failures cannot undo the switch
            // or prevent the new generation from running its post-commit work.
            try {
                manager.retirePrevious(previous);
            } catch (RuntimeException cleanup) {
                onCleanupFailure.accept(cleanup);
            } finally {
                candidate.globals().finishPublishedPlans();
            }
            ScriptTypeEnv.logger(scriptType).info("Finished reloading {} scripts", scriptType.name());
        } catch (NekoReloadException failure) {
            // A close hook from the previous generation can fail after the candidate is already active.
            if (candidate != null && manager.runtimeSnapshot() == candidate) throw failure;
            try { manager.discardCandidate(candidate); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            ScriptTypeEnv.logger(scriptType).error(
                    "[NEKO-1008] Transactional reload of {} scripts failed. Discarded the candidate generation; "
                            + "the active environment is unchanged.",
                    scriptType.name(), failure);
            throw failure;
        } finally {
            ReloadProgressTracker.finish(scriptType.name, success);
        }
    }

    private List<ScriptContainer> executeCandidate(long generation, RuntimeEnvironment candidate) {
        try {
            List<ScriptContainer> scripts = manager.discoverWithPacks();
            ScriptTypeEnv.logger(scriptType).info("Discovered {} {} scripts", scripts.size(), scriptType.name());
            step("discovered " + scripts.size() + " scripts");
            manager.executeCandidateScripts(scripts, candidate);
            step("candidate scripts executed");
            manager.checkCandidateAlive(generation);
            return scripts;
        } catch (NekoReloadException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw manager.reloadFailure(generation, ReloadPhase.EXECUTION, null, "script-execution", failure);
        }
    }

    private void prepareListeners(long generation, List<ScriptContainer> scripts) {
        // Resolve dispatch keys before exposing any listener on the production bus.
        try {
            for (var pending : manager.candidateListeners()) {
                try {
                    pending.prepareForActivation();
                } catch (Throwable failure) {
                    throw manager.reloadFailure(generation, ReloadPhase.EVENT_PLAN,
                            sourceOfScriptId(scripts, pending.scriptId()), "candidate-listener-plan", failure);
                }
            }
        } catch (NekoReloadException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw manager.reloadFailure(generation, ReloadPhase.EVENT_PLAN, null, "candidate-listener-plan", failure);
        }
        step("candidate event plan prepared");
    }

    private void collectDomains(long generation, RuntimeEnvironment candidate) {
        for (CandidateDomainCollector collector : List.copyOf(domainCollectors)) {
            if (collector.scriptType() != scriptType) continue;
            try {
                collector.collect(manager.collectionHandle(candidate.context()));
            } catch (NekoReloadException f) {
                throw f;
            } catch (Throwable t) {
                throw manager.reloadFailure(generation, ReloadPhase.DOMAIN_PLAN, null,
                        "domain-collect:" + collector.domain(),
                        new IllegalStateException(scriptType.name + " candidate domain collection failed for '"
                                + collector.domain() + "'", t));
            }
        }
        step("candidate domain plans collected");
    }

    private void step(String message) {
        ReloadProgressTracker.step(scriptType.name, message);
    }

    private static String sourceOfScriptId(List<ScriptContainer> candidateScripts, String scriptId) {
        if (candidateScripts == null || scriptId == null || scriptId.isBlank()) return null;
        for (ScriptContainer script : candidateScripts) {
            if (scriptId.equals(String.valueOf(script.id))) {
                return ScriptManager.sourceOf(script);
            }
        }
        return null;
    }

    void runTests() {
        ScriptTypeEnv.logger(scriptType).info("Running TEST scripts");

        reload();
        flushTestTimers();

        ScriptTypeEnv.logger(scriptType).info("Finished running TEST scripts");
    }

    private void flushTestTimers() {
        // Keep the timer queue and its context lock on the same generation throughout the loop.
        RuntimeEnvironment env = manager.runtimeSnapshot();
        NekoNodeRuntime nodeRuntime = env.nodeRuntime();
        Context context = env.context();
        if (nodeRuntime == null || context == null) return;
        // Allow asynchronous assertions to run without waiting indefinitely for repeating timers.
        for (int i = 0; i < 1000 && nodeRuntime.hasPendingTimers(); i++) {
            synchronized (context) {
                nodeRuntime.flushReadyTimers();
            }
            try {
                Thread.sleep(1L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        synchronized (context) {
            nodeRuntime.flushReadyTimers();
        }
    }

    List<ScriptContainer> reloadFile(String filePath, Consumer<String> onEntryRemoved) throws IOException {
        manager.discoverScripts();
        Path target = resolveScriptPath(filePath);

        if (scriptType == ScriptType.STARTUP) {
            // Reposting only the changed STARTUP entry would drop other scripts' custom event listeners.
            List<ScriptContainer> matched = manager.discoveredScripts().stream()
                    .filter(script -> script.path.normalize().toAbsolutePath().equals(target))
                    .toList();
            if (matched.isEmpty()) {
                throw new IOException("No loaded STARTUP entry matches " + displayScriptPath(target)
                        + ". Reload the whole STARTUP environment first if this file has not been loaded yet.");
            }
            ScriptTypeEnv.logger(scriptType).info(
                    "Falling back to a full STARTUP reload for {} because registrations cannot be undone",
                    displayScriptPath(target));
            // The caller already holds the reload permit. A nested reload request would be rejected.
            reload();
            List<ScriptContainer> reloadedMatches = manager.discoveredScripts().stream()
                    .filter(script -> script.path.normalize().toAbsolutePath().equals(target))
                    .toList();
            return reloadedMatches.isEmpty() ? matched : reloadedMatches;
        }

        return new FileReload(manager.getOrCreateEnvironment(), onEntryRemoved).run(target);
    }

    /// All affected entries share one environment. A killed context must not be recreated mid-reload.
    private final class FileReload {
        private final RuntimeEnvironment environment;
        private final Consumer<String> onEntryRemoved;

        FileReload(RuntimeEnvironment environment, Consumer<String> onEntryRemoved) {
            this.environment = environment;
            this.onEntryRemoved = onEntryRemoved;
        }

        List<ScriptContainer> run(Path target) throws IOException {
            List<ScriptContainer> targets = select(target);
            if (targets.isEmpty()) {
                throw new IOException("No loaded entry depends on " + displayScriptPath(target)
                        + ". Reload the whole " + scriptType.name() + " environment first if this dependency has not been loaded yet.");
            }
            ScriptTypeEnv.logger(scriptType).info("Reloading {} file {}; {} affected entries",
                    scriptType.name(), displayScriptPath(target), targets.size());
            int next = 0;
            try {
                invalidate(target, targets);
                while (next < targets.size() && !manager.isActiveFailed()) {
                    ScriptContainer entry = targets.get(next++);
                    remove(entry);
                    execute(entry);
                }
            } finally {
                // Invalidated but unexecuted entries must not retain their previous callbacks.
                if (next < targets.size()) {
                    manager.releaseAll(targets.subList(next, targets.size()).stream()
                            .<Runnable>map(entry -> () -> remove(entry)).toArray(Runnable[]::new));
                }
            }
            return targets;
        }

        private List<ScriptContainer> select(Path target) {
            Set<String> affectedIds = new HashSet<>();
            Context ctx = environment.context();
            synchronized (ctx) {
                Value affected = ctx.eval("js", "globalThis.__nekoScriptLoader.affectedEntries")
                        .execute("./" + rootRelativePath(target));
                if (affected.hasArrayElements()) {
                    for (long i = 0; i < affected.getArraySize(); i++) {
                        affectedIds.add(affected.getArrayElement(i).asString());
                    }
                }
            }
            // Preserve discovery order. A new entry has no dependency graph record yet.
            List<ScriptContainer> affected = manager.discoveredScripts().stream()
                    .filter(script -> affectedIds.contains(rootRelativePath(script.path))).toList();
            if (!affected.isEmpty()) return affected;
            return manager.discoveredScripts().stream().filter(script -> script.path.toAbsolutePath().normalize().equals(target))
                    .limit(1).toList();
        }

        private void invalidate(Path target, List<ScriptContainer> targets) {
            environment.moduleSession().invalidate(target);
            // Graal caches module instances by URI. Re-run every importer against the new tree.
            Context ctx = environment.context();
            synchronized (ctx) {
                Value invalidateTree = ctx.eval("js", "globalThis.__nekoScriptLoader.invalidateModuleTree");
                for (ScriptContainer script : targets) {
                    invalidateTree.execute("./" + rootRelativePath(script.path));
                }
                ctx.eval("js", "globalThis.__nekoScriptLoader.invalidateAffectedModules")
                        .execute("./" + rootRelativePath(target));
            }
        }

        private void remove(ScriptContainer script) {
            String id = script.id.toString();
            manager.forgetEntry(id);
            manager.releaseAll(() -> ScriptContextRegistry.closeScope(environment.context(), id),
                    () -> manager.scriptEventBridge.clearListeners(scriptType, id),
                    () -> { if (environment.nodeRuntime() != null) environment.nodeRuntime().timers().cancelScript(id); },
                    () -> manager.errorTracker.clear(script.id),
                    () -> manager.errorTracker.clearByScriptPath(scriptType, rootRelativePath(script.path)),
                    () -> onEntryRemoved.accept(id));
        }

        private void execute(ScriptContainer script) {
            script.preload();
            manager.reportPreloadFailure(script, null);
            manager.executeActiveEntry(script, environment);
        }
    }

    Path resolveScriptPath(String filePath) throws IOException {
        if (ScriptTypeEnv.scriptsDir(scriptType) == null) {
            throw new IOException("Script type has no script directory: " + scriptType.name());
        }
        if (filePath == null || filePath.isBlank()) {
            throw new IOException("Script file path is empty.");
        }
        String normalizedText = filePath.replace('\\', '/');
        String rootPrefix = scriptType.name + "/";
        if (normalizedText.startsWith(rootPrefix)) {
            normalizedText = normalizedText.substring(rootPrefix.length());
        }
        // Strip the physical directory prefix before resolving against the scripts directory.
        String scriptsDirPrefix = ScriptTypeEnv.scriptsDir(scriptType).getFileName() + "/";
        if (normalizedText.startsWith(scriptsDirPrefix)) {
            normalizedText = normalizedText.substring(scriptsDirPrefix.length());
        }
        Path relative = Path.of(normalizedText).normalize();
        if (relative.isAbsolute() || relative.startsWith("..")) {
            throw new IOException("Invalid script file path: " + filePath);
        }
        Path target = ScriptTypeEnv.scriptsDir(scriptType).resolve(relative).normalize().toAbsolutePath();
        Path root = ScriptTypeEnv.scriptsDir(scriptType).normalize().toAbsolutePath();
        if (!target.startsWith(root)) {
            throw new IOException("Script file is outside " + scriptType.name() + " scripts: " + filePath);
        }
        if (!Files.isRegularFile(target) || !manager.preparationCache.filePolicy().isSupportedScriptFile(target)) {
            throw new IOException("Unsupported or missing script file: " + filePath);
        }
        return target;
    }

    private String rootRelativePath(Path path) {
        Path root = paths.root().toAbsolutePath().normalize();
        Path normalized = path.toAbsolutePath().normalize();
        return root.relativize(normalized).toString().replace('\\', '/');
    }

    private String displayScriptPath(Path path) {
        return scriptType.name + "/" + ScriptTypeEnv.scriptsDir(scriptType).relativize(path).toString().replace('\\', '/');
    }
}
