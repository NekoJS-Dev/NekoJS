package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.ScriptId;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.core.JavaClassLoadTelemetry;
import com.tkisor.nekojs.core.JavaClassLoadTelemetrySink;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.ScriptLocator;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.ErrorTracker;
import com.tkisor.nekojs.core.error.ScriptError;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.core.log.LoggerStream;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.node.NekoNodeRuntime;
import com.tkisor.nekojs.core.pack.PackExecutionPlan;
import com.tkisor.nekojs.core.pack.PackScriptBatches;
import com.tkisor.nekojs.core.pack.PackRuntimeView;
import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.core.state.GenerationGlobals;
import com.tkisor.nekojs.core.state.GlobalStateException;
import com.tkisor.nekojs.script.ScriptLifecycleController.Action;
import com.tkisor.nekojs.script.ScriptLifecycleController.Permit;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/// Owns the active and candidate generations for one script type. Lifecycle entry points
/// share this instance's monitor, including the final teardown after a close request.
public final class ScriptManager implements AutoCloseable {

    // Callback lookups use strong keys. Every registered context must retire through closeRuntimeResources.
    private static final Map<Context, ScriptManager> CONTEXT_TO_MANAGER = new ConcurrentHashMap<>();

    public static ScriptManager from(Context context) {
        ScriptManager sm = CONTEXT_TO_MANAGER.get(context);
        if (sm == null) {
            throw new IllegalStateException("No ScriptManager registered for Context: " + context);
        }
        return sm;
    }

    public static void reportContextKilled(Context context, Throwable t) {
        if (context == null || !ScriptExecutor.isContextTerminated(t)) return;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager != null) {
            manager.markContextKilled(context);
        }
    }

    /// Suppress callbacks from superseded generations. Unregistered contexts rely on caller-side error handling.
    public static boolean isContextDead(Context context) {
        if (context == null) return false;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null) return false;
        // Graal can return distinct but equal wrappers for the same context.
        Context active = manager.runtime.context();
        if (active != null && active.equals(context)) {
            return manager.contextKilled || !manager.packActivationAllowed.getAsBoolean();
        }
        Context candidate = manager.candidateContext;
        if (candidate != null && candidate.equals(context)) {
            return manager.candidateKilled;
        }
        return true;
    }

    /// Prepared listeners may already be on the bus before the state batch is published.
    public static boolean isCandidateContext(Context context) {
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        return manager != null && manager.candidateContext != null && manager.candidateContext.equals(context);
    }

    /// Returns -1 unless the context owns the live, committed generation.
    public static long activeGenerationOf(Context context) {
        if (context == null) return -1L;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null || manager.lifecycle.isClosed()) return -1L;
        Context active = manager.runtime.context();
        if ((active == null || !active.equals(context)) || manager.contextKilled) return -1L;
        return manager.generation;
    }

    final ScriptEventBridge scriptEventBridge;
    final IPluginRuntime pluginRuntime;
    private final ScriptPropertyRegistry scriptProperties;
    final ErrorTracker errorTracker;
    private final ScriptExecutor scriptExecutor;
    private final ScriptEnvironmentFactory environmentFactory;
    // Mutable module entries belong to generation sessions, not the root cache.
    final NekoModulePipelineCache preparationCache;

    public final ScriptType scriptType;

    // Tick readers need one volatile snapshot so a context and its timers always belong to the same generation.
    record RuntimeEnvironment(Context context, NekoNodeRuntime nodeRuntime,
                              LoggerStream outStream, LoggerStream errStream,
                              GenerationGlobals globals, NekoModulePipelineCache moduleSession,
                              ScriptScope.Group scopes) {
        static final RuntimeEnvironment EMPTY = new RuntimeEnvironment(null, null, null, null, null, null, null);

        // The registry indexes groups weakly. Pin the group until this environment is retired.
        RuntimeEnvironment(ScriptEnvironmentFactory.Environment env, NekoModulePipelineCache session) {
            this(env.context(), env.nodeRuntime(), env.outStream(), env.errStream(), env.globals(), session,
                    ScriptContextRegistry.scopesOf(env.context()));
        }

        boolean isEmpty() {
            return context == null;
        }
    }

    private volatile RuntimeEnvironment runtime = RuntimeEnvironment.EMPTY;
    private List<ScriptContainer> scripts;
    private volatile Map<String, Path> mixinCandidateSources = Map.of();
    private final Map<String, PackScriptView> executionEntries =
            new LinkedHashMap<>();

    /// Reports active outcomes without rescanning sources.
    public synchronized PackRuntimeView packRuntimeView() {
        return new PackRuntimeView(scriptType, generation,
                isActiveFailed(), List.copyOf(executionEntries.values()));
    }

    /// Preload diagnostics here must not replace active errors or outcomes.
    public synchronized PackExecutionPlan packExecutionPlan() {
        ScriptPackRegistry.get().refreshLocalPacks();
        var batches = new PackScriptBatches(ScriptLocator.discover(scriptType, scriptProperties, preparationCache.filePolicy()));
        List<PackScriptView> entries = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (var batch : batches.ordered()) {
            for (var script : batch) script.preload();
            var order = ScriptLoadOrderSorter.applyAfterOrder(batch, ScriptContainer::shouldRun);
            if (order.hasProblems()) warnings.add(order.describe());
            for (var script : batch) entries.add(PackScriptView.of(script, false));
        }
        return new PackExecutionPlan(scriptType, entries, String.join("; ", warnings),
                ScriptPackRegistry.get().dependencyPlan(scriptType).blocked());
    }

    RuntimeEnvironment runtimeSnapshot() { return runtime; }
    List<ScriptContainer> discoveredScripts() { return scripts; }
    List<EventBusJS.PendingListener> candidateListeners() { return List.copyOf(pendingListeners); }
    CandidateDomainCollector.Handle collectionHandle(Context context) { return new CandidateCollectionHandleImpl(context); }

    void forgetEntry(String id) {
        executionEntries.remove(id);
        activePackListeners.removeIf(listener -> id.equals(listener.scriptId()));
    }

    private void recordExecution(ScriptContainer script) {
        var entry = PackScriptView.of(script, true);
        executionEntries.put(entry.scriptId(), entry);
    }

    // Lifecycle writes hold the monitor, but diagnostic readers do not.
    private volatile long generation;

    // Candidate timers can run during evaluation, so their failures must not affect the active context.
    private volatile Context candidateContext;
    private volatile RuntimeEnvironment candidateEnvironment;
    private volatile boolean candidateKilled;
    private boolean replayingDeclarations;
    private ScriptContainer candidateKillScript;

    private final List<EventBusJS.PendingListener> pendingListeners = new ArrayList<>();
    private final CopyOnWriteArrayList<EventBusJS.PendingListener> activePackListeners =
            new CopyOnWriteArrayList<>();

    private volatile boolean contextKilled;

    final ScriptLifecycleController lifecycle;
    private final ScriptReloadCoordinator reloads;

    /// The root owns the preparation cache and collector registry across generation changes.
    public ScriptManager(ScriptType scriptType, ScriptEventBridge scriptEventBridge, IPluginRuntime pluginRuntime, ScriptPropertyRegistry scriptProperties, ErrorTracker errorTracker, NekoJSPaths paths, SandboxConfig sandboxConfig, ScriptEnvironmentFactory environmentFactory, List<CandidateDomainCollector> domainCollectors, NekoModulePipelineCache preparationCache) {
        this.scriptType = scriptType;
        this.scriptEventBridge = scriptEventBridge;
        this.pluginRuntime = pluginRuntime;
        this.scriptProperties = scriptProperties;
        this.errorTracker = errorTracker;
        this.scriptExecutor = new ScriptExecutor(errorTracker, paths, sandboxConfig, this::markContextKilled);
        this.environmentFactory = environmentFactory;
        this.lifecycle = new ScriptLifecycleController(scriptType, this::generationId);
        this.reloads = new ScriptReloadCoordinator(this, paths, domainCollectors);
        this.preparationCache = preparationCache;
    }

    public long generationId() {
        return generation;
    }

    private String packInstance;
    private Path packModuleRoot;
    private volatile BooleanSupplier packActivationAllowed = () -> true;
    private Supplier<List<ScriptContainer>> packDiscovery;

    public Collection<ScriptError> packErrors() { return errorTracker.getAllErrors(); }
    public Context activeContextForPackOwner() { return runtime.context(); }
    public List<EventBusJS.PendingListener> activeListenersForPackOwner() { return List.copyOf(activePackListeners); }
    public void restrictPackModules(Path root) { packModuleRoot = root; }
    public void requestPackClose(boolean interrupt) {
        lifecycle.requestClose();
        if (interrupt) interruptCandidateBestEffort();
    }

    /// Rollback may retain the active manager, so cancellation targets only the candidate.
    public void cancelPackCandidate() { interruptCandidateBestEffort(); }

    public void configurePackPartition(String instance,
            Supplier<List<ScriptContainer>> discovery) {
        if (!runtime.isEmpty()) throw new IllegalStateException("[NEKO-1017] Cannot repartition an active script manager");
        packInstance = instance;
        packDiscovery = Objects.requireNonNull(discovery);
    }

    /// The root controls activation for the entire batch.
    public synchronized PreparedPack preparePackCandidate(List<ScriptContainer> entries,
            Consumer<Context> initialize) {
        entries = new ArrayList<>(entries);
        Permit permit = lifecycle.enter(Action.PACK_PREPARE);
        RuntimeEnvironment candidate = null;
        try {
            candidate = createCandidateEnvironment(generation + 1);
            initialize.accept(candidate.context());
            installCandidateBindings(candidate);
            loadCandidateScripts(entries, candidate.context(), candidate.nodeRuntime());
            if (candidateKilled) throw new IllegalStateException("[NEKO-1017] Package candidate context was terminated");
            for (var listener : candidateListeners()) listener.prepareForActivation();
            return new PreparedPack(candidate, runtime, List.copyOf(entries), permit);
        } catch (Throwable failure) {
            try { discardCandidate(candidate); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            finally { permit.close(); }
            if (failure instanceof RuntimeException exception) throw exception;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException("[NEKO-1017] Package candidate preparation failed", failure);
        }
    }

    public final class PreparedPack implements AutoCloseable {
        private final Permit permit;
        private final RuntimeEnvironment candidate;
        private final RuntimeEnvironment previous;
        private final List<ScriptContainer> entries;
        private ScriptBindingSchema.Snapshot previousSchema;
        private Map<ScriptId, ScriptError> previousErrors;
        private boolean metadataPublished;
        private boolean committed;
        private boolean finished;
        private BooleanSupplier activationAllowed = () -> true;

        private PreparedPack(RuntimeEnvironment candidate, RuntimeEnvironment previous,
                             List<ScriptContainer> entries, Permit permit) {
            this.permit = permit;
            this.candidate = candidate;
            this.previous = previous;
            this.entries = entries;
        }

        public Context context() { return candidate.context(); }
        public ScriptManager owner() { return ScriptManager.this; }
        public Context previousContext() { return previous.context(); }
        public GenerationGlobals globals() { return candidate.globals(); }
        public List<EventBusJS.PendingListener> listeners() { return candidateListeners(); }
        public CandidateDomainCollector.Handle collectionHandle() { return ScriptManager.this.collectionHandle(context()); }
        public void activationGuard(BooleanSupplier guard) { activationAllowed = Objects.requireNonNull(guard); }

        public void assertCanCommit() {
            if (lifecycle.isStopping() || candidateKilled) {
                throw new IllegalStateException("[NEKO-1017] Package candidate was preempted before commit");
            }
        }

        /// Publish reversible metadata before committing irreversible state.
        public void publishMetadata() {
            assertCanCommit();
            previousSchema = candidate.moduleSession().snapshotBindingSchema(scriptType);
            previousErrors = defaultErrorTracker() == null ? Map.of() : defaultErrorTracker().snapshotType(scriptType);
            metadataPublished = true;
            environmentFactory.publishEnvironmentBindings(context(), candidate.moduleSession());
            if (defaultErrorTracker() != null) defaultErrorTracker().publishCandidateErrors(scriptType, context());
            activateModuleViews(context(), candidate.moduleSession(), generation + 1);
        }

        /// Switch routes without running guest code. Retire old resources only after all routes switch.
        public void commitRoute() {
            packActivationAllowed = activationAllowed;
            contextKilled = false;
            runtime = candidate;
            scripts = entries;
            generation++;
            executionEntries.clear();
            for (var script : entries) {
                var view = PackScriptView.of(script, true);
                executionEntries.put(view.scriptId(), view);
            }
            candidateContext = null;
            candidateEnvironment = null;
            candidateKilled = false;
            activePackListeners.clear(); activePackListeners.addAll(pendingListeners);
            pendingListeners.clear();
            lifecycle.clearActiveFailed();
            committed = true;
        }

        @Override
        public void close() {
            synchronized (ScriptManager.this) {
                if (finished) return;
                finished = true;
                try {
                    if (committed) {
                        if (!previous.isEmpty()) closeRuntimeResources(previous);
                    } else {
                        releaseAll(() -> {
                            if (metadataPublished) {
                                candidate.moduleSession().restoreBindingSchema(scriptType, previousSchema);
                                if (defaultErrorTracker() != null) defaultErrorTracker().restoreType(scriptType, previousErrors);
                            }
                        }, () -> discardCandidate(candidate));
                    }
                } finally {
                    permit.close();
                }
            }
        }
    }

    /// Retained declarations rebuild shared tables only. Their nested subscriptions were
    /// installed during the original activation and must not be duplicated on the live bus.
    public static void collectDomainDeclaration(EventBusJS.PendingListener listener, Object event) {
        Context context = listener.listenerValue().getContext();
        var owner = from(context);
        boolean retained = context.equals(owner.runtime.context());
        synchronized (context) {
            if (isContextDead(context)) throw new IllegalStateException("[NEKO-1017] Domain participant activation is unavailable");
            boolean previous = owner.replayingDeclarations;
            owner.replayingDeclarations = retained;
            try {
                listener.executeForCollection(event);
            } finally {
                owner.replayingDeclarations = previous;
            }
        }
    }

    /// A true result handles the registration during preparation or replay.
    /// Otherwise the caller activates the listener.
    public static boolean collectPendingListener(Context context, EventBusJS.PendingListener pending) {
        if (context == null || pending == null) return false;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null) return false;
        Context candidate = manager.candidateContext;
        if (candidate == null || !candidate.equals(context)) {
            if (context.equals(manager.runtime.context())) {
                if (manager.replayingDeclarations) return true;
                manager.activePackListeners.add(pending);
            }
            return false;
        }
        manager.pendingListeners.add(pending);
        return true;
    }

    /// Drop the callback's strong reference when its registration is individually removed.
    public static void forgetActiveListener(Context context, EventBusJS.PendingListener listener) {
        if (context == null) return;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager != null) manager.activePackListeners.remove(listener);
    }

    /// Only engine-resolved local entries can supply a mixin source.
    public static Path mixinCandidateSource(Context context) {
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null || manager.candidateContext == null || !manager.candidateContext.equals(context)
                || manager.candidateEnvironment == null) throw new IllegalStateException("[NEKO-4091] Mixin registration requires an executing candidate Context");
        if (!manager.candidateEnvironment.moduleSession().onlyLocalSources()) throw new IllegalStateException("[NEKO-4091] Mixin registration rejects candidate sessions with remote sources");
        String scriptId = ScriptContextRegistry.currentScriptIdOf(context);
        Path source = manager.mixinCandidateSources.get(scriptId);
        if (source == null) throw new IllegalStateException("[NEKO-4091] Candidate entry source is unavailable: script=" + scriptId);
        return source;
    }

    /// Recheck provenance after loading all candidate dependencies.
    public static boolean mixinCandidateOnlyLocal(Context context) {
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        return manager != null && manager.candidateContext != null && manager.candidateContext.equals(context)
                && manager.candidateEnvironment != null && manager.candidateEnvironment.moduleSession().onlyLocalSources();
    }

    /// Native interception bypasses script callbacks while any candidate is preparing.
    public static boolean isAnyCandidatePreparing() {
        return CONTEXT_TO_MANAGER.values().stream().anyMatch(manager -> manager.candidateContext != null);
    }

    /// Candidate plans are validated and published together.
    public static boolean registerCandidatePlan(Context context,
            CandidateStatePlan plan) {
        if (context == null || plan == null) return false;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null) return false;
        Context candidate = manager.candidateContext;
        if (candidate == null || !candidate.equals(context)) return false;
        RuntimeEnvironment candidateEnvironment = manager.candidateEnvironment;
        if (candidateEnvironment == null || candidateEnvironment.globals() == null) return false;
        candidateEnvironment.globals().addPlan(plan);
        return true;
    }

    /// The owning generation releases the root. A null result must abort creation, not fall back to a global registry.
    public static UiRootBinding registerUiRoot(Context context,
            GenerationGlobals.UiRoot root) {
        if (context == null || root == null) return null;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null) return null;
        RuntimeEnvironment candidateEnvironment = manager.candidateEnvironment;
        if (candidateEnvironment != null && candidateEnvironment.context() != null
                && candidateEnvironment.context().equals(context)
                && candidateEnvironment.globals() != null) {
            candidateEnvironment.globals().registerUiRoot(root);
            return new UiRootBinding(candidateEnvironment.globals(), true, manager.generation + 1);
        }
        RuntimeEnvironment active = manager.runtime;
        if (active.context() != null && active.context().equals(context) && active.globals() != null) {
            active.globals().registerUiRoot(root);
            return new UiRootBinding(active.globals(), false, manager.generation);
        }
        return null;
    }

    public record UiRootBinding(GenerationGlobals globals,
                                boolean candidate, long generation) {}

    private final class CandidateCollectionHandleImpl implements CandidateDomainCollector.Handle {

        private final Context candidate;

        CandidateCollectionHandleImpl(Context candidate) {
            this.candidate = candidate;
        }

        @Override
        public Context candidateContext() {
            return candidate;
        }

        @Override
        public ScriptType scriptType() {
            return ScriptManager.this.scriptType;
        }

        @Override
        public List<EventBusJS.PendingListener> listenersOf(
                EventBusJS<?, ?> bus) {
            if (bus.canDispatch()) {
                // Collection has no dispatch key and must not broadcast to unrelated listeners.
                throw new UnsupportedOperationException(
                        "domain collection dispatch does not support key-dispatched buses: " + bus);
            }
            List<EventBusJS.PendingListener> ofBus = new ArrayList<>();
            for (EventBusJS.PendingListener pending : pendingListeners) {
                if (pending.owner() == bus) {
                    ofBus.add(pending);
                }
            }
            // Match bus priority order and preserve registration order for ties.
            ofBus.sort((a, b) -> -Byte.compare(a.priority(), b.priority()));
            return List.copyOf(ofBus);
        }

        @Override
        public void execute(EventBusJS.PendingListener listener, Object event) {
            listener.executeForCollection(event);
        }

        @Override
        public void registerPlan(CandidateStatePlan plan) {
            if (!registerCandidatePlan(candidate, plan)) {
                throw new IllegalStateException("candidate plan registration failed for " + plan.domain()
                        + ": source context is not the candidate being built");
            }
        }
    }

    /// Reject reentrant lifecycle requests on this thread. Pair with noteCallbackExit in a finally block.
    public static void noteCallbackEnter() {
        ScriptLifecycleGate.enterCallback();
    }

    public static void noteCallbackExit() {
        ScriptLifecycleGate.exitCallback();
    }

    public boolean isActiveFailed() {
        return lifecycle.isActiveFailed();
    }

    public boolean isClosed() {
        return lifecycle.isClosed();
    }

    public boolean isCloseRequested() {
        return lifecycle.isCloseRequested();
    }

    /// Gate rejections return a decision. Accepted reloads run synchronously and propagate failures.
    public synchronized ScriptLifecycleGate.Decision requestReload() {
        return lifecycle.requestReload(reloads::reload);
    }

    /// Runs on the calling thread under the manager monitor. Nested lifecycle calls still pass through the gate.
    public synchronized <T> T scheduleOnOwner(Callable<T> work) throws Exception {
        if (lifecycle.isClosed()) {
            throw new IllegalStateException(
                    "ScriptManager[" + scriptType.name + "] is closed; scheduleOnOwner rejected");
        }
        if (work == null) {
            throw new NullPointerException("scheduleOnOwner work");
        }
        return work.call();
    }

    public void setJavaClassLoadTelemetrySink(JavaClassLoadTelemetrySink sink) {
        JavaClassLoadTelemetry.setSink(sink);
    }

    void markContextKilled(Context context) {
        Context candidate = this.candidateContext;
        if (candidate != null && candidate.equals(context)) {
            this.candidateKilled = true;
        } else {
            Context active = this.runtime.context();
            if (active == null || !active.equals(context)) {
                // A late callback from a retired generation must not isolate its replacement.
                return;
            }
            this.contextKilled = true;
            // Only explicit lifecycle work may recover a failed generation.
            this.lifecycle.markActiveFailed();
        }
    }

    synchronized RuntimeEnvironment getOrCreateEnvironment() {
        if (runtime.isEmpty() || contextKilled) {
            if (!runtime.isEmpty()) {
                // A rebuild starts empty. Only a reload restores script registrations.
                resetEnvironment();
            }
            NekoModulePipelineCache moduleSession = preparationCache.openSession(scriptType,
                    preparationCache.activeBindingSchemaView(scriptType));
            ScriptEnvironmentFactory.Environment env;
            RuntimeEnvironment created = null;
            GenerationGlobals generation =
                    environmentFactory.newGeneration(scriptType, false);
            try {
                env = environmentFactory.createContext(scriptType, generation, moduleSession);
                created = new RuntimeEnvironment(env, moduleSession);
                environmentFactory.installEnvironmentBindings(env.context(), scriptType, env.globals(), moduleSession);
                environmentFactory.publishEnvironmentBindings(env.context(), moduleSession);
            } catch (RuntimeException | Error failure) {
                if (created != null) {
                    closeRuntimeResources(created);
                } else {
                    generation.close();
                    moduleSession.closeSession();
                }
                throw failure;
            }
            activateModuleViews(created.context(), moduleSession, this.generation + 1);
            this.runtime = created;
            CONTEXT_TO_MANAGER.put(created.context(), this);
            ScriptContextRegistry.bind(created.context(), scriptType);
            contextKilled = false;
            lifecycle.clearActiveFailed();
            this.generation++;
            return created;
        }
        return runtime;
    }

    private Context getOrCreateContext() {
        return getOrCreateEnvironment().context();
    }

    public void discoverScripts() {
        List<ScriptContainer> discovered = discoverWithPacks();
        this.scripts = discovered;
        ScriptTypeEnv.logger(scriptType).info("Discovered {} {} scripts", discovered.size(), scriptType.name());
    }

    List<ScriptContainer> discoverWithPacks() {
        if (packDiscovery != null) return new ArrayList<>(packDiscovery.get());
        ScriptPackRegistry.get().refreshLocalPacks();
        return ScriptLocator.discover(scriptType, scriptProperties, preparationCache.filePolicy());
    }

    /// Unmount world packs without retiring the context or disturbing other packs.
    public synchronized void clearWorldPackListeners(List<ScriptPack> packs) {
        clearPackListeners(packs, ScriptPackScope.WORLD);
    }

    /// Legacy packs share the base context. Retire their callbacks even if local reload fails.
    public synchronized void clearRemotePackListeners(List<ScriptPack> packs) {
        clearPackListeners(packs, ScriptPackScope.SERVER_CACHE);
    }

    private void clearPackListeners(List<ScriptPack> packs, ScriptPackScope scope) {
        releaseAll(packs.stream().filter(pack -> pack.scope() == scope).<Runnable>map(pack -> () -> {
            String prefix = pack.scriptIdPrefix(scriptType);
            RuntimeEnvironment active = runtime;
            releaseAll(() -> ScriptContextRegistry.closeScopesByPrefix(active.context(), prefix),
                    () -> scriptEventBridge.clearListenersByPrefix(scriptType, prefix),
                    () -> { if (active.nodeRuntime() != null) active.nodeRuntime().timers().cancelScriptByPrefix(prefix); },
                    () -> activePackListeners.removeIf(listener -> listener.scriptId() != null && listener.scriptId().startsWith(prefix)),
                    () -> executionEntries.values().removeIf(entry -> entry.scriptId().startsWith(prefix)));
        }).toArray(Runnable[]::new));
    }

    public synchronized void loadScripts() {
        if (scriptType != ScriptType.STARTUP && scriptEventBridge.requiresTransactionalLoad(scriptType)) {
            reloadScripts();
            return;
        }
        try (Permit ignored = lifecycle.enter(Action.LOAD)) {
            reloads.load();
            // A kill during this load must survive until explicit recovery.
            if (!contextKilled) lifecycle.clearActiveFailed();
        }
    }

    void loadActiveScripts() {
        executionEntries.clear();
        List<ScriptContainer> entries = scripts;
        if (!prepareScriptsForLoad(entries, null)) return;
        for (ScriptContainer script : entries) executeActiveEntry(script, null);
    }

    /// Initial load resolves its environment lazily. A file reload pins one environment for all importers.
    void executeActiveEntry(ScriptContainer script, RuntimeEnvironment pinned) {
        if (script.shouldRun()) {
            RuntimeEnvironment env = pinned == null ? getOrCreateEnvironment() : pinned;
            scriptExecutor.executeEntry(env.context(), script, env.nodeRuntime(), env.moduleSession());
        }
        recordExecution(script);
    }

    private boolean prepareScriptsForLoad(List<ScriptContainer> scriptsToLoad, Context context) {
        if (scriptsToLoad == null || scriptsToLoad.isEmpty()) {
            ScriptTypeEnv.logger(scriptType).info("No {} scripts to load", scriptType.name());
            return false;
        }
        for (var script : scriptsToLoad) {
            script.preload();
            reportPreloadFailure(script, context);
        }
        ScriptLoadOrderSorter.Result orderResult =
                ScriptLoadOrderSorter.applyAfterOrder(scriptsToLoad, ScriptContainer::shouldRun);
        if (orderResult.hasProblems()) {
            ScriptTypeEnv.logger(scriptType).warn("[NEKO-1004] Problem with 'after' dependency ordering for {} scripts: {}", scriptType.name(), orderResult.describe());
        }
        return true;
    }

    void reportPreloadFailure(ScriptContainer script, Context context) {
        if (script.disabled && script.lastError != null) {
            errorTracker.record(context, script, script.lastError);
            ScriptTypeEnv.logger(scriptType).error("[NEKO-1005] Could not read script {}; skipping it: {}", script.path, script.lastError.toString());
        }
    }

    public synchronized void reloadScripts() {
        try (Permit ignored = lifecycle.enter(Action.RELOAD)) {
            reloads.reload();
        }
    }

    /// Returns retirement warnings separately from a rejected candidate. The original
    /// failure is logged when releasing the old generation's resources.
    public synchronized List<String> reloadWithCleanupReport() {
        try (Permit ignored = lifecycle.enter(Action.RELOAD)) {
            List<String> failures = new ArrayList<>();
            reloads.reload(failure -> failures.add(failure.toString()));
            return List.copyOf(failures);
        }
    }

    void installCandidateBindings(RuntimeEnvironment candidate) {
        environmentFactory.installEnvironmentBindings(candidate.context(), scriptType,
                candidate.globals(), candidate.moduleSession());
    }

    void executeCandidateScripts(List<ScriptContainer> entries, RuntimeEnvironment candidate) {
        candidateKilled = false;
        candidateKillScript = null;
        pluginRuntime.fireBeforeScriptsLoaded(scriptType);
        try {
            loadCandidateScripts(entries, candidate.context(), candidate.nodeRuntime());
        } finally {
            pluginRuntime.fireAfterScriptsLoaded(scriptType);
        }
    }

    void checkCandidateAlive(long candidateGeneration) {
        if (!candidateKilled) return;
        boolean preempted = lifecycle.isStopping();
        throw reloadFailure(candidateGeneration, ReloadPhase.EXECUTION, sourceOf(candidateKillScript),
                preempted ? "close-preempted" : "candidate-killed",
                new RuntimeException(scriptType.name() + (preempted
                        ? " reload preempted by close during candidate execution"
                        : " candidate context was terminated during reload")));
    }

    /// Install candidate routing before evaluation so callback failures reach the correct generation.
    RuntimeEnvironment createCandidateEnvironment(long candidateGeneration) {
        GenerationGlobals candidateGlobals =
                packInstance == null ? environmentFactory.newGeneration(scriptType, true)
                        : environmentFactory.globalStores().newPackGeneration(scriptType, packInstance, true);
        NekoModulePipelineCache moduleSession = preparationCache.openSession(scriptType, ScriptBindingSchema.emptyView());
        if (packModuleRoot != null) moduleSession.restrictToPackRoot(packModuleRoot);
        ScriptEnvironmentFactory.Environment candidate;
        try {
            candidate = environmentFactory.createContext(scriptType, candidateGlobals, moduleSession);
        } catch (RuntimeException | Error failure) {
            candidateGlobals.discard();
            moduleSession.closeSession();
            throw failure;
        }
        RuntimeEnvironment candidateEnvironment = new RuntimeEnvironment(candidate, moduleSession);
        try {
            activateCandidateModuleViews(candidate.context(), moduleSession, candidateGeneration);
            CONTEXT_TO_MANAGER.put(candidate.context(), this);
            ScriptContextRegistry.bind(candidate.context(), scriptType);
            this.candidateContext = candidate.context();
            this.candidateEnvironment = candidateEnvironment;
            this.candidateKilled = false;
            this.candidateKillScript = null;
            this.pendingListeners.clear();
            return candidateEnvironment;
        } catch (Throwable failure) {
            try {
                releaseAll(() -> discardCandidateModuleViews(candidate.context()),
                        () -> closeRuntimeResources(candidateEnvironment));
            } catch (Throwable cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error errorFailure) throw errorFailure;
            throw new IllegalStateException("Failed to register candidate NekoJS environment", failure);
        }
    }

    /// Publish reversible metadata and prepare listeners before committing the joint state plan.
    /// Retire the previous runtime only after the new generation owns production routing.
    void commitGeneration(long candidateGeneration, RuntimeEnvironment candidateEnvironment,
            List<ScriptContainer> candidateScripts, RuntimeEnvironment oldEnvironment) {
        var candidateEntries = candidateScripts.stream()
                .map(script -> PackScriptView.of(script, true)).toList();
        DefaultErrorTracker defaultTracker = defaultErrorTracker();
        ScriptBindingSchema.Snapshot oldSchema =
                candidateEnvironment.moduleSession().snapshotBindingSchema(scriptType);
        Map<ScriptId, ScriptError> oldErrors =
                defaultTracker == null ? Map.of() : defaultTracker.snapshotType(scriptType);
        List<EventBusJS.PendingListener> activation =
                List.copyOf(this.pendingListeners);
        ScriptEventBridge.ListenerBatch listenerBatch = null;
        try {
            environmentFactory.publishEnvironmentBindings(
                    candidateEnvironment.context(), candidateEnvironment.moduleSession());
            if (defaultTracker != null) {
                defaultTracker.publishCandidateErrors(scriptType, candidateEnvironment.context());
            }
            activateModuleViews(candidateEnvironment.context(), candidateEnvironment.moduleSession(),
                    candidateGeneration);
            // Keep the old listeners installed until joint publication succeeds.
            listenerBatch = scriptEventBridge.prepareCandidateListeners(scriptType, activation);
            try {
                candidateEnvironment.globals().publishJoint();
            } catch (GlobalStateException e) {
                throw reloadFailure(candidateGeneration, ReloadPhase.STATE_PLAN, null, e.domain(), e);
            } catch (Throwable stateFailure) {
                    throw reloadFailure(candidateGeneration, ReloadPhase.STATE_PLAN, null,
                    "state-plan-unknown", stateFailure);
            }
            listenerBatch.finish();
            this.runtime = candidateEnvironment;
            this.scripts = candidateScripts;
            this.generation = candidateGeneration;
            this.executionEntries.clear();
            for (var entry : candidateEntries) this.executionEntries.put(entry.scriptId(), entry);
            this.contextKilled = false;
            this.candidateContext = null;
            this.candidateEnvironment = null;
            this.candidateKilled = false;
            this.activePackListeners.clear(); this.activePackListeners.addAll(this.pendingListeners);
            this.pendingListeners.clear();
            lifecycle.clearActiveFailed();
        } catch (Throwable failure) {
            Throwable rollbackFailure = null;
            if (listenerBatch != null) {
                try {
                    listenerBatch.rollback();
                } catch (Throwable cleanup) {
                    rollbackFailure = cleanup;
                }
            }
            for (var pending : activation) {
                try {
                    pending.deactivate();
                } catch (Throwable cleanup) {
                    if (rollbackFailure == null) rollbackFailure = cleanup;
                    else rollbackFailure.addSuppressed(cleanup);
                }
            }
            try {
                candidateEnvironment.moduleSession().restoreBindingSchema(scriptType, oldSchema);
            } catch (Throwable cleanup) {
                if (rollbackFailure == null) rollbackFailure = cleanup;
                else rollbackFailure.addSuppressed(cleanup);
            }
            if (defaultTracker != null) {
                try {
                    defaultTracker.restoreType(scriptType, oldErrors);
                    if (oldEnvironment.isEmpty()) {
                        defaultTracker.removeActiveModuleViews(scriptType);
                    } else {
                        activateModuleViews(oldEnvironment.context(), oldEnvironment.moduleSession(),
                                this.generation);
                    }
                } catch (Throwable cleanup) {
                    if (rollbackFailure == null) rollbackFailure = cleanup;
                    else rollbackFailure.addSuppressed(cleanup);
                }
            }
            if (rollbackFailure != null) failure.addSuppressed(rollbackFailure);
            if (failure instanceof NekoReloadException reloadFailure) throw reloadFailure;
            throw reloadFailure(candidateGeneration, ReloadPhase.COMMIT, null,
                    "candidate-commit", failure);
        }
    }

    void retirePrevious(RuntimeEnvironment previous) {
        if (!previous.isEmpty()) closeRuntimeResources(previous);
    }

    /// Discard candidate-owned resources without closing the active session or root bindings.
    void discardCandidate(RuntimeEnvironment candidateEnvironment) {
        RuntimeEnvironment candidate = candidateEnvironment != null
                ? candidateEnvironment : this.candidateEnvironment;
        this.pendingListeners.clear();
        this.candidateContext = null;
        this.candidateEnvironment = null;
        this.candidateKilled = false;
        this.candidateKillScript = null;
        releaseAll(
                () -> discardCandidateModuleViews(candidate == null ? null : candidate.context()),
                () -> {
                    if (!runtime.isEmpty() && runtime.moduleSession() != null) {
                        activateModuleViews(runtime.context(), runtime.moduleSession(), this.generation);
                    }
                },
                () -> { if (candidate != null && candidate.globals() != null) candidate.globals().discard(); },
                () -> { if (candidate != null && !candidate.isEmpty()) closeRuntimeResources(candidate); });
    }

    /// Keep the first terminating entry for failure attribution.
    private void loadCandidateScripts(List<ScriptContainer> scriptsToLoad, Context context, NekoNodeRuntime nodeRuntime) {
        mixinCandidateSources = scriptsToLoad.stream().collect(Collectors.toUnmodifiableMap(
                script -> String.valueOf(script.id), script -> script.path));
        if (!prepareScriptsForLoad(scriptsToLoad, context)) {
            return;
        }
        for (ScriptContainer script : scriptsToLoad) {
            if (lifecycle.isStopping()) {
                throw reloadFailure(this.generation + 1, ReloadPhase.EXECUTION,
                        sourceOf(script), "close-preempted",
                        new IllegalStateException(scriptType.name()
                                + " candidate execution preempted by close before script "
                                + script.id));
            }
            if (script.lastError != null) {
                throw reloadFailure(this.generation + 1, ReloadPhase.PREPARATION,
                        sourceOf(script), "script-preload", script.lastError);
            }
            if (!script.shouldRun()) {
                continue;
            }
            boolean killedBefore = this.candidateKilled;
            scriptExecutor.executeEntry(context, script, nodeRuntime,
                    this.candidateEnvironment.moduleSession());
            if (!killedBefore && this.candidateKilled && this.candidateKillScript == null) {
                this.candidateKillScript = script;
            }
            if (!this.candidateKilled && script.lastError != null) {
                throw reloadFailure(this.generation + 1, ReloadPhase.EXECUTION,
                        sourceOf(script), isCloseInterruption(script.lastError)
                                ? "close-preempted" : "script-execution", script.lastError);
            }
        }
    }

    /// Classify a close interrupt without treating the active Context as terminated.
    private boolean isCloseInterruption(Throwable failure) {
        if (!lifecycle.isStopping()) {
            return false;
        }
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PolyglotException interruption && interruption.isInterrupted()) {
                return true;
            }
        }
        return false;
    }

    static String sourceOf(ScriptContainer script) {
        if (script == null) return null;
        try {
            return script.type.name + "/" + ScriptTypeEnv.scriptsDir(script.type)
                    .relativize(script.path).toString().replace('\\', '/');
        } catch (Exception ignored) {
            return script.path.toString();
        }
    }

    NekoReloadException reloadFailure(long generation, ReloadPhase phase, String sourceLocation,
            String domain, Throwable cause) {
        return new NekoReloadException(new ReloadFailureReport(
                scriptType, generation, phase, sourceLocation,
                "ScriptManager[" + scriptType.name + "]", domain, cause));
    }

    public synchronized List<ScriptContainer> reloadScriptFile(String filePath) throws IOException {
        return runFileReload(filePath, ignored -> {});
    }

    /// The removal hook runs under the lifecycle gate and receives the previous registration owner.
    public synchronized FileReloadResult reloadScriptFile(String filePath, Consumer<String> onEntryRemoved) throws IOException {
        List<ScriptContainer> affected = runFileReload(filePath, onEntryRemoved);
        // STARTUP falls back to a full load. The legacy list API still returns only the matched entry.
        return FileReloadResult.capture(scriptType == ScriptType.STARTUP ? scripts : affected, executionEntries);
    }

    private List<ScriptContainer> runFileReload(String filePath, Consumer<String> onEntryRemoved) throws IOException {
        Objects.requireNonNull(onEntryRemoved, "onEntryRemoved");
        try (Permit ignored = lifecycle.enterFile(filePath)) {
            return reloads.reloadFile(filePath, onEntryRemoved);
        }
    }

    public Optional<ScriptContainer> resolveScriptFile(String filePath) throws IOException {
        discoverScripts();
        Path target = reloads.resolveScriptPath(filePath);
        return scripts.stream()
                .filter(script -> script.path.normalize().toAbsolutePath().equals(target))
                .findFirst();
    }

    private void fullReloadCleanup () {
        executionEntries.clear();
        activePackListeners.clear();
        releaseAll(() -> scriptEventBridge.clearListeners(scriptType),
                () -> errorTracker.clearByType(scriptType),
                () -> { if (!runtime.isEmpty() && packInstance == null) runtime.moduleSession().clear(scriptType); });
    }

    private DefaultErrorTracker defaultErrorTracker() {
        return errorTracker instanceof DefaultErrorTracker defaultTracker ? defaultTracker : null;
    }

    private void activateModuleViews(Context context, NekoModulePipelineCache moduleSession, long generation) {
        DefaultErrorTracker defaultTracker = defaultErrorTracker();
        if (defaultTracker != null) {
            defaultTracker.activateModuleViews(scriptType, context, moduleSession, generation);
        }
    }

    private void activateCandidateModuleViews(Context context, NekoModulePipelineCache moduleSession,
                                              long candidateGeneration) {
        DefaultErrorTracker defaultTracker = defaultErrorTracker();
        if (defaultTracker != null) {
            defaultTracker.activateCandidateModuleViews(scriptType, context, moduleSession, candidateGeneration);
        }
    }

    private void discardCandidateModuleViews(Context context) {
        DefaultErrorTracker defaultTracker = defaultErrorTracker();
        if (defaultTracker != null) {
            defaultTracker.discardCandidateModuleViews(context);
        }
    }

    public synchronized void runTestScripts() {
        if (scriptType != ScriptType.TEST) {
            throw new IllegalStateException("runTestScripts() can only be called on TEST ScriptManager");
        }
        try (Permit ignored = lifecycle.enter(Action.TEST)) {
            reloads.runTests();
        }
    }

    void resetEnvironment() {
        RuntimeEnvironment oldEnvironment = this.runtime;
        try { releaseAll(this::fullReloadCleanup, this::closeBindings, () -> closeRuntimeResources(oldEnvironment)); }
        finally { this.runtime = RuntimeEnvironment.EMPTY; }
    }

    private void closeRuntimeResources(RuntimeEnvironment environment) {
        NekoNodeRuntime oldRuntime = environment.nodeRuntime();
        Context oldContext = environment.context();
        // Every owned release runs even if a previous one fails. Context teardown precedes
        // stream flushing, and generation cleanup never closes the root-owned stores.
        releaseAll(
                () -> { if (oldContext != null) ScriptContextRegistry.closeScopes(oldContext); },
                () -> { if (environment.globals() != null) environment.globals().close(); },
                () -> { if (oldRuntime != null) oldRuntime.close(); },
                () -> { if (oldContext != null) environmentFactory.discardEnvironmentBindings(oldContext, environment.moduleSession()); },
                () -> { if (oldContext != null && defaultErrorTracker() != null) defaultErrorTracker().removeModuleViews(oldContext); },
                () -> { if (oldContext != null) ScriptContextRegistry.unbind(oldContext); },
                () -> { if (oldContext != null) CONTEXT_TO_MANAGER.remove(oldContext); },
                () -> { if (oldContext != null) closeOwnedContext(oldContext); },
                () -> closeStreamQuietly(environment.outStream()),
                () -> closeStreamQuietly(environment.errStream()),
                () -> { if (environment.moduleSession() != null) environment.moduleSession().closeSession(); });
    }

    private static void closeOwnedContext(Context context) {
        synchronized (context) {
            try { context.close(); }
            catch (PolyglotException failure) {
                // Closing an already terminated context can rethrow its cancellation cause.
                if (!failure.isCancelled() && !ScriptExecutor.isContextTerminated(failure)) throw failure;
            }
        }
    }

    private void closeBindings() {
        // Pack managers borrow bindings. The owner closes each instance once, even across multiple exports.
        if (packInstance != null) return;
        Set<Binding> bindings = Collections.newSetFromMap(new IdentityHashMap<>());
        bindings.addAll(pluginRuntime.bindings(scriptType).values());
        pluginRuntime.moduleBindings(scriptType).forEach(export -> bindings.add(export.binding()));
        releaseAll(bindings.stream().<Runnable>map(binding -> () -> binding.close(scriptType)).toArray(Runnable[]::new));
    }

    void releaseAll(Runnable... releases) {
        Throwable first = null;
        for (Runnable release : releases) {
            try { release.run(); }
            catch (Throwable failure) {
                ScriptTypeEnv.logger(scriptType).error(
                        "[NEKO-1017] Script resource release failed; remaining resources continue closing: type={}", scriptType.name, failure);
                if (first == null) first = failure;
                else if (first != failure) first.addSuppressed(failure);
            }
        }
        if (first instanceof Error error) throw error;
        if (first instanceof RuntimeException exception) throw exception;
        if (first != null) throw new IllegalStateException("[NEKO-1017] Script resource release failed", first);
    }

    private static void closeStreamQuietly (LoggerStream stream){
        if (stream == null) return;
        try {
            stream.close();
        } catch (Throwable ignored) { // A flush failure must not interrupt teardown.
        }
    }

    @Override
    public void close() {
        lifecycle.close(this);
    }

    void closeResources() {
        try {
            releaseAll(() -> discardCandidate(candidateEnvironment), this::fullReloadCleanup,
                    this::closeBindings, () -> closeRuntimeResources(runtime));
        } finally {
            runtime = RuntimeEnvironment.EMPTY;
        }
    }

    /// Reload also checks for close requests between scripts and before commit.
    void interruptCandidateBestEffort() {
        Context candidate = this.candidateContext;
        if (candidate == null) {
            return;
        }
        try {
            candidate.interrupt(Duration.ofSeconds(5));
        } catch (Throwable ignored) {
        }
    }

    public boolean hasScripts () {
        return scripts != null && !scripts.isEmpty();
    }

    public void flushReadyNodeTimers () {
        // Lock the context from the same snapshot as the timers.
        RuntimeEnvironment env = this.runtime;
        Context context = env.context();
        NekoNodeRuntime nodeRuntime = env.nodeRuntime();
        if (context != null && nodeRuntime != null) {
            synchronized (context) {
                nodeRuntime.flushReadyTimers();
            }
        }
    }

    public static ScriptType getTypeFromContext (Context context){
        return ScriptContextRegistry.scriptTypeOf(context);
    }

    public static String switchCurrentScriptId (Context context, String scriptId){
        return ScriptContextRegistry.switchCurrentScriptId(context, scriptId);
    }

    public static void restoreCurrentScriptId (Context context, String scriptId){
        ScriptContextRegistry.restoreCurrentScriptId(context, scriptId);
    }

    public static String getCurrentScriptId (Context context){
        return ScriptContextRegistry.currentScriptIdOf(context);
    }
}
