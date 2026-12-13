package com.tkisor.nekojs.script;

import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.JavaClassLoadTelemetrySink;
import com.tkisor.nekojs.api.event.ScriptEventRegistrar;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.ScriptEvents;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.core.JavaClassLoadTelemetry;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.ScriptLocator;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.ErrorTracker;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.ScriptError;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.lifecycle.ReloadProgressTracker;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.core.log.LoggerStream;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.node.NekoNodeRuntime;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import graal.graalvm.polyglot.Value;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

import com.tkisor.nekojs.api.annotation.CalledByDynamicCode;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.ScriptId;
import com.tkisor.nekojs.core.pack.PackExecutionPlan;
import com.tkisor.nekojs.core.pack.PackRuntimeView;
import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.core.state.GenerationGlobals;
import com.tkisor.nekojs.core.state.GlobalStateException;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/// Manages the lifecycle of one [ScriptType]. The instance lock serializes loads, reloads
/// and teardown. Managed callbacks cannot start a load or reload; a startup reload can
/// nest one load. A close request blocks new loads and reloads.
public final class ScriptManager implements AutoCloseable {

    /// The map holds strong references to both Context and manager. Remove each entry during teardown.
    private static final Map<Context, ScriptManager> CONTEXT_TO_MANAGER = new ConcurrentHashMap<>();

    /**
     * Reverse lookup of the ScriptManager instance from a GraalVM Context.
     * Used in JS callback scenarios like EventBusJS / NekoNodeTimers, which only have a Context reference.
     */
    public static ScriptManager from(Context context) {
        ScriptManager sm = CONTEXT_TO_MANAGER.get(context);
        if (sm == null) {
            throw new IllegalStateException("No ScriptManager registered for Context: " + context);
        }
        return sm;
    }

    /**
     * Attributes a cancelled or resource-exhausted Context to its active or candidate generation.
     * Event and timer failures share this path; unregistered Contexts are ignored.
     */
    public static void reportContextKilled(Context context, Throwable t) {
        if (context == null || !ScriptExecutor.isContextTerminated(t)) return;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager != null) {
            manager.markContextKilled(context);
        }
    }

    /// Whether callbacks should skip this Context. Registered contexts are skipped if
    /// superseded, terminated or, for the active generation, blocked by pack activation.
    /// A null or unregistered Context returns `false`; callers still handle dispatch errors.
    public static boolean isContextDead(Context context) {
        if (context == null) return false;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null) return false;
        // Graal may return a different wrapper for the same Context. Compare by value.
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

    /** Prepared listeners can exist on a bus before the surrounding state batch publishes. */
    public static boolean isCandidateContext(Context context) {
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        return manager != null && manager.candidateContext != null && manager.candidateContext.equals(context);
    }

    /// Returns the committed generation for the open manager's active, non-terminated
    /// Context, or `-1` for any other Context. Use this to detect stale query tokens.
    public static long activeGenerationOf(Context context) {
        if (context == null) return -1L;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null || manager.lifecycleGate.isClosed()) return -1L;
        Context active = manager.runtime.context();
        if ((active == null || !active.equals(context)) || manager.contextKilled) return -1L;
        return manager.generation;
    }

    // ---- Instance fields ----

    private final ScriptEventBridge scriptEventBridge;
    private final IPluginRuntime pluginRuntime;
    private final ScriptPropertyRegistry scriptProperties;
    private final ErrorTracker errorTracker;
    private final NekoJSPaths paths;
    private final SandboxConfig sandboxConfig;
    private final ScriptExecutor scriptExecutor;
    private final ScriptEnvironmentFactory environmentFactory;
    /// Domain collectors shared with the runtime root in registration order.
    private final List<CandidateDomainCollector> domainCollectors;
    /// The shared cache opens a separate module session for each generation.
    private final NekoModulePipelineCache preparationCache;

    /**
     * The script type this manager handles.
     */
    public final ScriptType scriptType;

    /// Publish the Context and its resources as one volatile snapshot so lock-free readers
    /// always pair a runtime with its own Context.
    private record RuntimeEnvironment(Context context, NekoNodeRuntime nodeRuntime,
                                      LoggerStream outStream, LoggerStream errStream,
                                      GenerationGlobals globals,
                                      NekoModulePipelineCache moduleSession) {
        static final RuntimeEnvironment EMPTY = new RuntimeEnvironment(null, null, null, null, null, null);

        boolean isEmpty() {
            return context == null;
        }
    }

    private volatile RuntimeEnvironment runtime = RuntimeEnvironment.EMPTY;
    private List<ScriptContainer> scripts;
    private volatile Map<String, Path> mixinCandidateSources = Map.of();
    private final Map<String, PackScriptView> executionEntries =
            new LinkedHashMap<>();

    /** Reads completed active entry outcomes without entering a Context or rescanning sources. */
    public synchronized PackRuntimeView packRuntimeView() {
        return new PackRuntimeView(scriptType, generation,
                isActiveFailed(), List.copyOf(executionEntries.values()));
    }

    /** Builds a read-only file plan; preload diagnostics do not replace active errors or outcomes. */
    public synchronized PackExecutionPlan packExecutionPlan() {
        ScriptPackRegistry.get().refreshLocalPacks();
        List<ScriptContainer> planned = ScriptLocator.discover(scriptType, scriptProperties, preparationCache.filePolicy());
        for (ScriptContainer script : planned) script.preload();
        var order = ScriptLoadOrderSorter.applyAfterOrder(planned, ScriptContainer::shouldRun);
        return new PackExecutionPlan(scriptType,
                planned.stream().map(script -> PackScriptView.of(script, false)).toList(),
                order.hasProblems() ? order.describe() : "",
                ScriptPackRegistry.get().dependencyPlan().blocked());
    }

    private void recordExecution(ScriptContainer script) {
        var entry = PackScriptView.of(script, true);
        executionEntries.put(entry.scriptId(), entry);
    }

    /// Committed generation number, readable without taking the instance lock.
    private volatile long generation;

    /// Candidate timers can run during evaluation. Production dispatch skips candidate
    /// listeners until the generation switch.
    private volatile Context candidateContext;

    /// Close may interrupt the candidate before taking the lock. The pre-commit check
    /// decides whether the reload can proceed.
    private volatile RuntimeEnvironment candidateEnvironment;

    /** Candidate termination is tracked separately from the active {@link #contextKilled} state. */
    private volatile boolean candidateKilled;

    /** First candidate script whose execution terminated its Context, used for failure attribution. */
    private ScriptContainer candidateKillScript;

    /// Candidate listeners collected on the reload owner thread for batch activation.
    private final List<EventBusJS.PendingListener> pendingListeners = new ArrayList<>();
    private final CopyOnWriteArrayList<EventBusJS.PendingListener> activePackListeners =
            new CopyOnWriteArrayList<>();

    /** One-shot flag: the non-transactional semantics of a STARTUP reload are warned about only once (one
     * instance per ScriptType). */
    private boolean warnedStartupReloadNonTransactional;

    /** The active Context has terminated; callback dispatch stops until explicit lifecycle recovery. */
    private volatile boolean contextKilled;

    /** Owner-thread lifecycle policy for reentrancy, close priority and failed-active isolation. */
    private final ScriptLifecycleGate lifecycleGate = new ScriptLifecycleGate();

    // ---- Constructors ----

    /// Shares the root's preparation cache and collector list. Reloads see collectors
    /// registered after construction.
    public ScriptManager(ScriptType scriptType, ScriptEventBridge scriptEventBridge, IPluginRuntime pluginRuntime, ScriptPropertyRegistry scriptProperties, ErrorTracker errorTracker, NekoJSPaths paths, SandboxConfig sandboxConfig, ScriptEnvironmentFactory environmentFactory, List<CandidateDomainCollector> domainCollectors, NekoModulePipelineCache preparationCache) {
        this.scriptType = scriptType;
        this.scriptEventBridge = scriptEventBridge;
        this.pluginRuntime = pluginRuntime;
        this.scriptProperties = scriptProperties;
        this.errorTracker = errorTracker;
        this.paths = paths;
        this.sandboxConfig = sandboxConfig;
        this.scriptExecutor = new ScriptExecutor(errorTracker, paths, sandboxConfig, this::markContextKilled);
        this.environmentFactory = environmentFactory;
        this.domainCollectors = domainCollectors;
        this.preparationCache = preparationCache;
    }

    /** Number of the currently committed generation, used in diagnostics and failure results. Callers
     * must not rely on it as a stable contract. */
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
        lifecycleGate.requestClose();
        if (interrupt) interruptCandidateBestEffort();
    }

    /** Cancel preparation without closing a healthy active manager retained by rollback. */
    public void cancelPackCandidate() { interruptCandidateBestEffort(); }

    /** Root configures a partition before its first evaluation. */
    public void configurePackPartition(String instance,
            Supplier<List<ScriptContainer>> discovery) {
        if (!runtime.isEmpty()) throw new IllegalStateException("[NEKO-1017] Cannot repartition an active script manager");
        packInstance = instance;
        packDiscovery = Objects.requireNonNull(discovery);
    }

    /** A prepared unit stays inert until its root publishes the entire batch. */
    public synchronized PreparedPack preparePackCandidate(List<ScriptContainer> entries,
            Consumer<Context> initialize) {
        entries = new ArrayList<>(entries);
        var decision = lifecycleGate.tryEnter(ScriptLifecycleGate.Operation.RELOAD);
        if (decision != ScriptLifecycleGate.Decision.EXECUTED) throw reloadRejected(decision, "pack-prepare");
        RuntimeEnvironment candidate = null;
        try {
            candidate = createCandidateEnvironment(generation + 1);
            initialize.accept(candidate.context());
            environmentFactory.installEnvironmentBindings(candidate.context(), scriptType,
                    candidate.globals(), candidate.moduleSession());
            loadCandidateScripts(entries, candidate.context(), candidate.nodeRuntime());
            if (candidateKilled) throw new IllegalStateException("[NEKO-1017] Package candidate context was terminated");
            for (var listener : List.copyOf(pendingListeners)) listener.prepareForActivation();
            return new PreparedPack(candidate, runtime, List.copyOf(entries));
        } catch (Throwable failure) {
            try { discardCandidate(candidate); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            finally { lifecycleGate.exit(ScriptLifecycleGate.Operation.RELOAD); }
            if (failure instanceof RuntimeException exception) throw exception;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException("[NEKO-1017] Package candidate preparation failed", failure);
        }
    }

    public final class PreparedPack implements AutoCloseable {
        private final RuntimeEnvironment candidate;
        private final RuntimeEnvironment previous;
        private final List<ScriptContainer> entries;
        private ScriptBindingSchema.Snapshot previousSchema;
        private Map<ScriptId, ScriptError> previousErrors;
        private boolean metadataPublished;
        private boolean committed;
        private boolean finished;
        private BooleanSupplier activationAllowed = () -> true;

        private PreparedPack(RuntimeEnvironment candidate, RuntimeEnvironment previous, List<ScriptContainer> entries) {
            this.candidate = candidate;
            this.previous = previous;
            this.entries = entries;
        }

        public Context context() { return candidate.context(); }
        public Context previousContext() { return previous.context(); }
        public GenerationGlobals globals() { return candidate.globals(); }
        public List<EventBusJS.PendingListener> listeners() { return List.copyOf(pendingListeners); }
        public CandidateDomainCollector.Handle collectionHandle() { return new CandidateCollectionHandleImpl(context()); }
        public void activationGuard(BooleanSupplier guard) { activationAllowed = Objects.requireNonNull(guard); }

        public void assertCanCommit() {
            if (lifecycleGate.isCloseRequested() || lifecycleGate.isClosed() || candidateKilled) {
                throw new IllegalStateException("[NEKO-1017] Package candidate was preempted before commit");
            }
        }

        /** Publishes the metadata that can still be rolled back before the state that cannot. */
        public void publishMetadata() {
            assertCanCommit();
            previousSchema = candidate.moduleSession().snapshotBindingSchema(scriptType);
            previousErrors = defaultErrorTracker() == null ? Map.of() : defaultErrorTracker().snapshotType(scriptType);
            metadataPublished = true;
            environmentFactory.publishEnvironmentBindings(context(), candidate.moduleSession());
            if (defaultErrorTracker() != null) defaultErrorTracker().publishCandidateErrors(scriptType, context());
            activateModuleViews(context(), candidate.moduleSession(), generation + 1);
        }

        /** No guest code runs in this route switch. Old resources are released after every unit switches. */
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
            lifecycleGate.clearActiveFailed();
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
                    lifecycleGate.exit(ScriptLifecycleGate.Operation.RELOAD);
                }
            }
        }
    }

    /// On the reload owner thread, queues a candidate listener and returns `true`.
    /// A `false` result leaves activation to the caller.
    public static boolean collectPendingListener(Context context, EventBusJS.PendingListener pending) {
        if (context == null || pending == null) return false;
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        if (manager == null) return false;
        Context candidate = manager.candidateContext;
        if (candidate == null || !candidate.equals(context)) {
            if (context.equals(manager.runtime.context())) manager.activePackListeners.add(pending);
            return false;
        }
        manager.pendingListeners.add(pending);
        return true;
    }

    // ---- Candidate domain plans ----

    /** Returns only an engine-resolved candidate entry, never a caller-supplied path. */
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

    /** Preflight repeats provenance checks after the candidate has loaded all dependencies. */
    public static boolean mixinCandidateOnlyLocal(Context context) {
        ScriptManager manager = CONTEXT_TO_MANAGER.get(context);
        return manager != null && manager.candidateContext != null && manager.candidateContext.equals(context)
                && manager.candidateEnvironment != null && manager.candidateEnvironment.moduleSession().onlyLocalSources();
    }

    /** Native interception conservatively bypasses all script callbacks during any candidate transaction. */
    public static boolean isAnyCandidatePreparing() {
        return CONTEXT_TO_MANAGER.values().stream().anyMatch(manager -> manager.candidateContext != null);
    }

    /// Adds a plan to the current candidate for joint validation and publication.
    /// Returns `false` for a missing plan or a Context without candidate globals.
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

    // ---- UI roots owned by a generation ----

    /// Attaches a UI root to its candidate or active generation and returns the binding
    /// for epoch checks. A `null` result means creation must fail, not fall back to a global root.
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

    /** Generation binding result for a UI root: when the root attaches to a candidate, the number is the
     * next generation, still in flight. */
    public record UiRootBinding(GenerationGlobals globals,
                                boolean candidate, long generation) {}

    // Candidate collection handles are valid only during the collector call.

    /// Dispatches only this candidate's listeners for the requested bus, highest priority
    /// first and in registration order within a priority. Listener failures reach the collector.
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
                // Collection has no dispatch key, so it cannot select a keyed subset.
                throw new UnsupportedOperationException(
                        "domain collection dispatch does not support key-dispatched buses: " + bus);
            }
            List<EventBusJS.PendingListener> ofBus = new ArrayList<>();
            for (EventBusJS.PendingListener pending : pendingListeners) {
                if (pending.owner() == bus) {
                    ofBus.add(pending);
                }
            }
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

    // ---- Callback markers, public observation points and explicit scheduling entry points ----

    /// Marks a managed callback on the calling thread to block lifecycle reentry.
    /// Pair with [#noteCallbackExit()] in a `finally` block.
    public static void noteCallbackEnter() {
        ScriptLifecycleGate.enterCallback();
    }

    /** Marks the end of a managed callback, paired with {@link #noteCallbackEnter()}; call it in a
     * finally block. */
    public static void noteCallbackExit() {
        ScriptLifecycleGate.exitCallback();
    }

    /** Whether a terminated active generation is isolated pending explicit reload/load or close. */
    public boolean isActiveFailed() {
        return lifecycleGate.isActiveFailed();
    }

    /// Whether terminal close has finished. Further loads and reloads are rejected.
    public boolean isClosed() {
        return lifecycleGate.isClosed();
    }

    /**
     * Whether close has been requested but has not finished yet. A reload or load that has not
     * started yet is rejected because of it.
     */
    public boolean isCloseRequested() {
        return lifecycleGate.isCloseRequested();
    }

    /// Requests a synchronous reload from any thread. Returns the gate decision without
    /// running a rejected reload. Reload failures still throw [NekoReloadException].
    public synchronized ScriptLifecycleGate.Decision requestReload() {
        ScriptLifecycleGate.Decision decision =
                lifecycleGate.tryEnter(ScriptLifecycleGate.Operation.RELOAD);
        if (decision != ScriptLifecycleGate.Decision.EXECUTED) {
            return decision;
        }
        try {
            doReloadScripts();
            return ScriptLifecycleGate.Decision.EXECUTED;
        } finally {
            lifecycleGate.exit(ScriptLifecycleGate.Operation.RELOAD);
        }
    }

    /// Runs the work on the calling thread under the manager lock, unless already closed.
    /// Lifecycle calls inside the work must still pass the gate.
    public synchronized <T> T scheduleOnOwner(Callable<T> work) throws Exception {
        if (lifecycleGate.isClosed()) {
            throw new IllegalStateException(
                    "ScriptManager[" + scriptType.name + "] is closed; scheduleOnOwner rejected");
        }
        if (work == null) {
            throw new NullPointerException("scheduleOnOwner work");
        }
        return work.call();
    }

    // ---- Configuration ----

    public void setJavaClassLoadTelemetrySink(JavaClassLoadTelemetrySink sink) {
        JavaClassLoadTelemetry.setSink(sink);
    }

    // ---- Context access (lazy initialization) ----

    /** Marks termination only for the active or candidate Context, never an obsolete generation. */
    void markContextKilled(Context context) {
        Context candidate = this.candidateContext;
        if (candidate != null && candidate.equals(context)) {
            this.candidateKilled = true;
        } else {
            Context active = this.runtime.context();
            if (active == null || !active.equals(context)) {
                // A late termination report must not mark the new generation as failed.
                return;
            }
            this.contextKilled = true;
            // Dead callbacks remain isolated; only explicit lifecycle work may recover the active generation.
            this.lifecycleGate.markActiveFailed();
        }
    }

    private synchronized RuntimeEnvironment getOrCreateEnvironment() {
        if (runtime.isEmpty() || contextKilled) {
            if (!runtime.isEmpty()) {
                // A rebuild clears stale registrations but does not rerun scripts.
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
                created = new RuntimeEnvironment(
                        env.context(), env.nodeRuntime(), env.outStream(), env.errStream(), env.globals(), moduleSession);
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
            // Explicit lifecycle work can recover the active generation; callbacks cannot.
            lifecycleGate.clearActiveFailed();
            this.generation++;
            return created;
        }
        return runtime;
    }

    private Context getOrCreateContext() {
        return getOrCreateEnvironment().context();
    }

    // ---- Script discovery ----

    /**
     * Discovers the script files that belong to this type.
     */
    public void discoverScripts() {
        List<ScriptContainer> discovered = discoverWithPacks();
        this.scripts = discovered;
        ScriptTypeEnv.logger(scriptType).info("发现了 {} 个 {} 脚本 — scripts discovered", discovered.size(), scriptType.name());
    }

    /**
     * Refreshes local pack intent before discovery. World mounting remains lifecycle-owned.
     */
    private List<ScriptContainer> discoverWithPacks() {
        if (packDiscovery != null) return new ArrayList<>(packDiscovery.get());
        ScriptPackRegistry.get().refreshLocalPacks();
        return ScriptLocator.discover(scriptType, scriptProperties, preparationCache.filePolicy());
    }

    /**
     * Unregisters everything a world script pack registered on this type: it removes event
     * listeners by the pack's scriptId prefix (including dynamic event definitions) and cancels
     * its timers. Platform hooks call this on serverStopped and on disconnect. It is not a full
     * reload; the Context and the flat/global pack scripts stay alive.
     */
    public synchronized void clearWorldPackListeners(List<ScriptPack> packs) {
        for (ScriptPack pack : packs) {
            if (pack.scope() != ScriptPackScope.WORLD) continue;
            String prefix = pack.scriptIdPrefix(scriptType);
            scriptEventBridge.clearListenersByPrefix(scriptType, prefix);
            NekoNodeRuntime nodeRuntime = this.runtime.nodeRuntime();
            if (nodeRuntime != null) {
                nodeRuntime.timers().cancelScriptByPrefix(prefix);
            }
            executionEntries.values().removeIf(entry -> entry.scriptId().startsWith(prefix));
        }
    }

    // ---- Script loading and execution ----

    /// Runs scripts in load order. Non-startup types use a transactional reload when
    /// required by the event bridge.
    public synchronized void loadScripts() {
        if (scriptType != ScriptType.STARTUP && scriptEventBridge.requiresTransactionalLoad(scriptType)) {
            reloadScripts();
            return;
        }
        ScriptLifecycleGate.Decision decision =
                lifecycleGate.tryEnter(ScriptLifecycleGate.Operation.LOAD);
        if (decision != ScriptLifecycleGate.Decision.EXECUTED) {
            throw reloadRejected(decision, "load");
        }
        try {
            doLoadScripts();
            // Keep a failure reported during this load isolated until recovery.
            if (!contextKilled) {
                lifecycleGate.clearActiveFailed();
            }
        } finally {
            lifecycleGate.exit(ScriptLifecycleGate.Operation.LOAD);
        }
    }

    private void doLoadScripts() {
        // Initial loading owns its progress session; a nested STARTUP load leaves completion
        // to the surrounding reload when begin reports an existing session.
        final boolean progressOwned = ReloadProgressTracker.begin(scriptType.name, 1);
        try {
            pluginRuntime.fireBeforeScriptsLoaded(scriptType);
            try {
                loadScriptsInto(scripts);
                if (scriptType == ScriptType.STARTUP) {
                    flushReadyNodeTimers();
                    ScriptEvents.post(getScriptEventRegistrar());
                }
            } finally {
                pluginRuntime.fireAfterScriptsLoaded(scriptType);
            }
            ReloadProgressTracker.step(scriptType.name, "scripts executed");
            if (progressOwned) {
                ReloadProgressTracker.finish(scriptType.name, true);
            }
        } catch (Throwable t) {
            if (progressOwned) {
                ReloadProgressTracker.finish(scriptType.name, false);
            }
            throw t;
        }
    }

    /** Executes initial-load entries with the current environment and retains per-entry error attribution. */
    private void loadScriptsInto(List<ScriptContainer> scriptsToLoad) {
        executionEntries.clear();
        if (!prepareScriptsForLoad(scriptsToLoad)) {
            return;
        }
        for (ScriptContainer script : scriptsToLoad) {
            if (script.shouldRun()) {
                // Each entry observes the current owner-managed environment.
                RuntimeEnvironment env = getOrCreateEnvironment();
                scriptExecutor.executeEntry(env.context(), script, env.nodeRuntime(), env.moduleSession());
            }
            recordExecution(script);
        }
    }

    private boolean prepareScriptsForLoad(List<ScriptContainer> scriptsToLoad) {
        return prepareScriptsForLoad(scriptsToLoad, null);
    }

    private boolean prepareScriptsForLoad(List<ScriptContainer> scriptsToLoad, Context context) {
        if (scriptsToLoad == null || scriptsToLoad.isEmpty()) {
            ScriptTypeEnv.logger(scriptType).info("没有需要加载的 {} 脚本 — no scripts to load", scriptType.name());
            return false;
        }
        for (var script : scriptsToLoad) {
            script.preload();
            reportPreloadFailure(script, context);
        }
        ScriptLoadOrderSorter.Result orderResult =
                ScriptLoadOrderSorter.applyAfterOrder(scriptsToLoad, ScriptContainer::shouldRun);
        if (orderResult.hasProblems()) {
            ScriptTypeEnv.logger(scriptType).warn("[NEKO-1004] {} 脚本 after 依赖排序存在问题：{} — problem in after dependency order", scriptType.name(), orderResult.describe());
        }
        return true;
    }

    /// Report read failures before disabled entries are skipped.
    private void reportPreloadFailure(ScriptContainer script) {
        reportPreloadFailure(script, null);
    }

    private void reportPreloadFailure(ScriptContainer script, Context context) {
        if (script.disabled && script.lastError != null) {
            errorTracker.record(context, script, script.lastError);
            ScriptTypeEnv.logger(scriptType).error("[NEKO-1005] 无法读取脚本 {}，已跳过：{} — script unreadable, skipped", script.path, script.lastError.toString());
        }
    }

        // ---- Reload ----

        public synchronized void reloadScripts () {
            ScriptLifecycleGate.Decision decision =
                    lifecycleGate.tryEnter(ScriptLifecycleGate.Operation.RELOAD);
            if (decision != ScriptLifecycleGate.Decision.EXECUTED) {
                throw reloadRejected(decision, "reload");
            }
            try {
                doReloadScripts();
            } finally {
                lifecycleGate.exit(ScriptLifecycleGate.Operation.RELOAD);
            }
        }

        private void doReloadScripts () {
            ReloadProgressTracker.begin(scriptType.name, scriptType == ScriptType.STARTUP ? 3 : 5);
            boolean progressSuccess = false;
            try {
                ScriptTypeEnv.logger(scriptType).info("正在重载 {} 脚本... — reloading scripts", scriptType.name());
                if (scriptType == ScriptType.STARTUP) {
                    if (!warnedStartupReloadNonTransactional) {
                        warnedStartupReloadNonTransactional = true;
                        ScriptTypeEnv.logger(scriptType).warn(
                                "[NEKO-1006] {} 脚本重载为非事务式语义（STARTUP 涉及物品/方块/实体等不可逆注册，无法安全回滚）；"
                                        + "若重载期间脚本出错，已注册内容不会回退 — startup reload is not transactional",
                                scriptType.name());
                    }
                    // STARTUP registers things that cannot be undone (items, blocks, entities), so
                    // it cannot roll back safely. It keeps the reset+load behavior.
                    resetEnvironment();
                    ReloadProgressTracker.step(scriptType.name, "environment reset");
                    discoverScripts();
                    ReloadProgressTracker.step(scriptType.name, "scripts discovered");
                    loadScripts();
                    ReloadProgressTracker.step(scriptType.name, "scripts executed");
                } else {
                    reloadScriptsTransactional();
                }
                progressSuccess = true;
                ScriptTypeEnv.logger(scriptType).info("{} 脚本重载完毕 — script reload finished", scriptType.name());
            } finally {
                ReloadProgressTracker.finish(scriptType.name, progressSuccess);
            }
        }

        /// Builds and evaluates a candidate synchronously on the reload owner thread.
        /// Production timers stay on the active runtime while the candidate stages its
        /// listeners and managed writes. Discard a failed candidate without calling
        /// `Binding.close`, which can mutate process-wide registrations.
        private void reloadScriptsTransactional () {
            ReloadProgressTracker.begin(scriptType.name, 7);
            boolean progressSuccess = false;
            try {
                ScriptTypeEnv.logger(scriptType).info("正在重载 {} 脚本... — reloading scripts", scriptType.name());
                long candidateGeneration = this.generation + 1;
                RuntimeEnvironment oldEnvironment = this.runtime;
                RuntimeEnvironment candidateEnvironment = null;
                try {
                    // Stage errors by Context so a failed candidate cannot erase active diagnostics.
                    try {
                        candidateEnvironment = createCandidateEnvironment(candidateGeneration);
                    } catch (Throwable t) {
                        throw reloadFailure(candidateGeneration, ReloadPhase.PREPARATION, null, "candidate-context", t);
                    }
                    ReloadProgressTracker.step(scriptType.name, "candidate environment created");

                    try {
                        environmentFactory.installEnvironmentBindings(
                                candidateEnvironment.context(), scriptType, candidateEnvironment.globals(),
                                candidateEnvironment.moduleSession());
                    } catch (Throwable t) {
                        throw reloadFailure(candidateGeneration, ReloadPhase.BINDING, null, "binding-install", t);
                    }
                    ReloadProgressTracker.step(scriptType.name, "candidate bindings installed");

                    List<ScriptContainer> candidateScripts;
                    try {
                        candidateScripts = discoverWithPacks();
                        ScriptTypeEnv.logger(scriptType).info("发现了 {} 个 {} 脚本 — scripts discovered", candidateScripts.size(), scriptType.name());
                        ReloadProgressTracker.step(scriptType.name, "discovered " + candidateScripts.size() + " scripts");

                        this.candidateKilled = false;
                        this.candidateKillScript = null;
                        pluginRuntime.fireBeforeScriptsLoaded(scriptType);
                        try {
                            loadCandidateScripts(candidateScripts, candidateEnvironment.context(), candidateEnvironment.nodeRuntime());
                        } finally {
                            pluginRuntime.fireAfterScriptsLoaded(scriptType);
                        }
                        ReloadProgressTracker.step(scriptType.name, "candidate scripts executed");

                        if (this.candidateKilled) {
                            // Never commit a terminated candidate; preserve close-preemption attribution.
                            boolean preempted = lifecycleGate.isCloseRequested() || lifecycleGate.isClosed();
                            throw reloadFailure(candidateGeneration, ReloadPhase.EXECUTION,
                                    sourceOf(this.candidateKillScript),
                                    preempted ? "close-preempted" : "candidate-killed",
                                    new RuntimeException(scriptType.name()
                                            + (preempted
                                                    ? " reload preempted by close during candidate execution"
                                                    : " candidate context was terminated during reload")));
                        }
                    } catch (NekoReloadException f) {
                        throw f;
                    } catch (Throwable t) {
                        throw reloadFailure(candidateGeneration, ReloadPhase.EXECUTION, null, "script-execution", t);
                    }

                    // Resolve dispatch keys before activation to attribute failures to the registering script.
                    try {
                        for (var pending : List.copyOf(this.pendingListeners)) {
                            try {
                                pending.prepareForActivation();
                            } catch (Throwable t) {
                                throw reloadFailure(candidateGeneration, ReloadPhase.EVENT_PLAN,
                                        sourceOfScriptId(candidateScripts, pending.scriptId()),
                                        "candidate-listener-plan", t);
                            }
                        }
                    } catch (NekoReloadException f) {
                        throw f;
                    } catch (Throwable t) {
                        throw reloadFailure(candidateGeneration, ReloadPhase.EVENT_PLAN, null,
                                "candidate-listener-plan", t);
                    }
                    ReloadProgressTracker.step(scriptType.name, "candidate event plan prepared");

                    // Collectors see only candidate listeners and run in registration order.
                    for (CandidateDomainCollector collector : List.copyOf(domainCollectors)) {
                        if (collector.scriptType() != scriptType) continue;
                        try {
                            collector.collect(new CandidateCollectionHandleImpl(candidateEnvironment.context()));
                        } catch (NekoReloadException f) {
                            throw f;
                        } catch (Throwable t) {
                            throw reloadFailure(candidateGeneration, ReloadPhase.DOMAIN_PLAN, null,
                                    "domain-collect:" + collector.domain(),
                                    new IllegalStateException(scriptType.name + " candidate domain collection failed for '"
                                            + collector.domain() + "'", t));
                        }
                    }
                    ReloadProgressTracker.step(scriptType.name, "candidate domain plans collected");

                    // Detect conflicts early. publishJoint must recheck under the publication lock.
                    try {
                        candidateEnvironment.globals().preflightJoint();
                    } catch (GlobalStateException e) {
                        throw reloadFailure(candidateGeneration, ReloadPhase.STATE_PLAN, null, e.domain(), e);
                    } catch (Throwable t) {
                        throw reloadFailure(candidateGeneration, ReloadPhase.STATE_PLAN, null,
                                "state-plan-unknown", t);
                    }
                    ReloadProgressTracker.step(scriptType.name, "candidate state plan validated");

                    // A close request observed before commit takes precedence.
                    if (lifecycleGate.isCloseRequested() || lifecycleGate.isClosed()) {
                        throw reloadFailure(candidateGeneration, ReloadPhase.COMMIT, null,
                                "close-preempted",
                                new IllegalStateException(scriptType.name()
                                        + " reload preempted by close before commit"));
                    }

                    commitGeneration(candidateGeneration, candidateEnvironment, candidateScripts, oldEnvironment);
                    ReloadProgressTracker.step(scriptType.name, "committed");
                    progressSuccess = true;
                    ScriptTypeEnv.logger(scriptType).info("{} 脚本重载完毕 — script reload finished", scriptType.name());
                } catch (NekoReloadException f) {
                    try { discardCandidate(candidateEnvironment); }
                    catch (Throwable cleanup) { f.addSuppressed(cleanup); }
                    ScriptTypeEnv.logger(scriptType).error("[NEKO-1008] {} 脚本事务重载失败，候选 generation 已关闭，active 环境保持不变 — transactional script reload failed",
                            scriptType.name(), f);
                    throw f;
                }
            } finally {
                ReloadProgressTracker.finish(scriptType.name, progressSuccess);
            }
        }

        /// Registers the candidate before binding so timer callbacks can check its liveness.
        private RuntimeEnvironment createCandidateEnvironment (long candidateGeneration) {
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
            RuntimeEnvironment candidateEnvironment = new RuntimeEnvironment(
                    candidate.context(), candidate.nodeRuntime(), candidate.outStream(),
                    candidate.errStream(), candidate.globals(), moduleSession);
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
                discardCandidateModuleViews(candidate.context());
                environmentFactory.discardEnvironmentBindings(candidate.context(), moduleSession);
                CONTEXT_TO_MANAGER.remove(candidate.context());
                ScriptContextRegistry.unbind(candidate.context());
                closeRuntimeResources(candidateEnvironment);
                if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
                if (failure instanceof Error errorFailure) throw errorFailure;
                throw new IllegalStateException("Failed to register candidate NekoJS environment", failure);
            }
        }

        /// Switches the runtime after joint state publication and listener finalization.
        /// If publication or the switch fails, attempt to roll back the listener batch,
        /// deactivate candidate listeners and restore the previous schema and diagnostics.
        private void commitGeneration (long candidateGeneration, RuntimeEnvironment candidateEnvironment,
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
                // Prepare keeps old listener tokens installed while the remaining state commit
                // runs. Finish only after schema/errors/globals have all published successfully.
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
                lifecycleGate.clearActiveFailed();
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
            if (!oldEnvironment.isEmpty()) {
                closeRuntimeResources(oldEnvironment);
            }
            candidateEnvironment.globals().finishPublishedPlans();
        }

        /// Releases the candidate and restores the active module views, if any.
        private void discardCandidate (RuntimeEnvironment candidateEnvironment) {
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

        /**
         * Runs the candidate scripts one by one. The first script that triggers a candidate kill
         * is recorded and used as the source location of the failure result.
         */
        private void loadCandidateScripts (List<ScriptContainer> scriptsToLoad, Context context, NekoNodeRuntime nodeRuntime) {
            mixinCandidateSources = scriptsToLoad.stream().collect(Collectors.toUnmodifiableMap(
                    script -> String.valueOf(script.id), script -> script.path));
            if (!prepareScriptsForLoad(scriptsToLoad, context)) {
                return;
            }
            for (ScriptContainer script : scriptsToLoad) {
                // Cancellation point between scripts: once close is requested, no new candidate
                // script work starts.
                if (lifecycleGate.isCloseRequested() || lifecycleGate.isClosed()) {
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

        /** Classifies close's nonterminal Graal interrupt without marking active resources as killed. */
        private boolean isCloseInterruption(Throwable failure) {
            if (!lifecycleGate.isCloseRequested() && !lifecycleGate.isClosed()) {
                return false;
            }
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof PolyglotException interruption && interruption.isInterrupted()) {
                    return true;
                }
            }
            return false;
        }

        private static String sourceOf (ScriptContainer script) {
            if (script == null) return null;
            try {
                return script.type.name + "/" + ScriptTypeEnv.scriptsDir(script.type)
                        .relativize(script.path).toString().replace('\\', '/');
            } catch (Exception ignored) {
                return script.path.toString();
            }
        }

        /**
         * Finds a script in this candidate batch by its registered script id (the text form of
         * {@code ScriptContextRegistry.currentScriptIdOf} equal to {@code ScriptContainer.id}),
         * to use as the source location of a failure in a candidate pending listener. Returns
         * null when the script is not found (for example it was removed), so the failure result
         * leaves the location empty instead of making one up.
         */
        private static String sourceOfScriptId (List<ScriptContainer> candidateScripts, String scriptId) {
            if (candidateScripts == null || scriptId == null || scriptId.isBlank()) return null;
            for (ScriptContainer script : candidateScripts) {
                if (scriptId.equals(String.valueOf(script.id))) {
                    return sourceOf(script);
                }
            }
            return null;
        }

        private NekoReloadException reloadFailure (long generation, ReloadPhase phase, String sourceLocation,
                String domain, Throwable cause) {
            return new NekoReloadException(new ReloadFailureReport(
                    scriptType, generation, phase, sourceLocation,
                    "ScriptManager[" + scriptType.name + "]", domain, cause));
        }

        /**
         * Structured failure for a gate rejection. Reentrancy or a request from inside a
         * callback, closing, and already closed each get their own domain. It does not recurse
         * and does not wait on itself.
         */
        private NekoReloadException reloadRejected (ScriptLifecycleGate.Decision decision, String action) {
            return reloadFailure(this.generation, ReloadPhase.PREPARATION, null,
                    action + "-rejected:" + decision.name(),
                    new IllegalStateException("ScriptManager[" + scriptType.name + "] " + action
                            + " rejected (" + decision.name() + "): " + rejectReason(decision)));
        }

        private static String rejectReason (ScriptLifecycleGate.Decision decision) {
            return switch (decision) {
                case REJECTED_REENTRANT -> "reentrant lifecycle or managed-callback request; recursion refused";
                case REJECTED_CLOSING -> "close in progress; close is prioritized over not-started work";
                case REJECTED_CLOSED -> "manager is closed";
                default -> "unexpected decision " + decision;
            };
        }

        public synchronized List<ScriptContainer> reloadScriptFile (String filePath) throws IOException {
            // Reload scheduling gate: a single-file reload and a whole-batch reload share one
            // mutual exclusion point, so a type still has a single sequence.
            ScriptLifecycleGate.Decision decision =
                    lifecycleGate.tryEnter(ScriptLifecycleGate.Operation.RELOAD);
            if (decision != ScriptLifecycleGate.Decision.EXECUTED) {
                throw new IOException("ScriptManager[" + scriptType.name + "] reload file " + filePath
                        + " rejected (" + decision.name() + "): " + rejectReason(decision));
            }
            try {
                return doReloadScriptFile(filePath);
            } finally {
                lifecycleGate.exit(ScriptLifecycleGate.Operation.RELOAD);
            }
        }

        private List<ScriptContainer> doReloadScriptFile (String filePath) throws IOException {
            discoverScripts();
            Path target = resolveScriptPath(filePath);

            if (scriptType == ScriptType.STARTUP) {
                // STARTUP registrations are irreversible/non-transactional and ScriptEvents
                // definitions are recreated by a full load (resetEnvironment + discoverScripts
                // + loadScripts + ScriptEvents.post). Re-posting only the affected listeners
                // would wipe unaffected custom-event listener tokens, so a targeted STARTUP
                // reload degrades to a full STARTUP reload.
                List<ScriptContainer> matched = scripts.stream()
                        .filter(script -> script.path.normalize().toAbsolutePath().equals(target))
                        .toList();
                if (matched.isEmpty()) {
                    throw new IOException("No loaded STARTUP entry matches " + displayScriptPath(target)
                            + ". Reload the whole STARTUP environment first if this file has not been loaded yet.");
                }
                ScriptTypeEnv.logger(scriptType).info("正在重载 STARTUP 脚本文件 {}：STARTUP 注册不可逆，退化为完整 STARTUP 重载 — startup file reload falls back to full reload", displayScriptPath(target));
                // Already inside the RELOAD gate: run the body directly instead of passing the
                // gate again, since a nested RELOAD would be rejected.
                doReloadScripts();
                List<ScriptContainer> reloadedMatches = scripts.stream()
                        .filter(script -> script.path.normalize().toAbsolutePath().equals(target))
                        .toList();
                return reloadedMatches.isEmpty() ? matched : reloadedMatches;
            }

            List<ScriptContainer> targets = reloadTargets(target);
            if (targets.isEmpty()) {
                throw new IOException("No loaded entry depends on " + displayScriptPath(target) + ". Reload the whole " + scriptType.name() + " environment first if this dependency has not been loaded yet.");
            }
            ScriptTypeEnv.logger(scriptType).info("正在重载 {} 脚本文件 {}，受影响入口 {} 个... — reloading one script file", scriptType.name(), displayScriptPath(target), targets.size());

            currentModuleSession().invalidate(target);
            Context ctx = getOrCreateContext();
            String modulePath = "./" + rootRelativePath(target);

            // Graal caches modules by URI, so affected entries must rerun to see new exports.
            // On failure, clean up registrations for entries whose rerun did not finish.
            int rerunCount = 0;
            try {
                synchronized (ctx) {
                    for (ScriptContainer script : targets) {
                        String entryPath = "./" + rootRelativePath(script.path);
                        ctx.eval("js", "globalThis.__nekoScriptLoader.invalidateModuleTree").execute(entryPath);
                    }
                    ctx.eval("js", "globalThis.__nekoScriptLoader.invalidateAffectedModules").execute(modulePath);
                }

                while (rerunCount < targets.size()) {
                    reloadEntryScript(getOrCreateContext(), targets.get(rerunCount));
                    rerunCount++;
                }
            } finally {
                for (int i = rerunCount; i < targets.size(); i++) {
                    cleanupScriptEntry(targets.get(i));
                }
            }

            ScriptTypeEnv.logger(scriptType).info("{} 脚本文件 {} 重载完毕 — script file reload finished", scriptType.name(), displayScriptPath(target));
            return targets;
        }

        public Optional<ScriptContainer> resolveScriptFile (String filePath) throws IOException {
            discoverScripts();
            Path target = resolveScriptPath(filePath);
            return scripts.stream()
                    .filter(script -> script.path.normalize().toAbsolutePath().equals(target))
                    .findFirst();
        }

        private List<ScriptContainer> reloadTargets (Path target){
            Optional<ScriptContainer> directEntry = scripts.stream()
                    .filter(script -> script.path.normalize().toAbsolutePath().equals(target))
                    .findFirst();
            Context ctx = getOrCreateContext();
            String modulePath = "./" + rootRelativePath(target);
            List<String> affectedIds = new ArrayList<>();
            synchronized (ctx) {
                Value affected = ctx.eval("js", "globalThis.__nekoScriptLoader.affectedEntries").execute(modulePath);
                if (affected.hasArrayElements()) {
                    for (long i = 0; i < affected.getArraySize(); i++) {
                        affectedIds.add(affected.getArrayElement(i).asString());
                    }
                }
            }
            List<ScriptContainer> affectedEntries = scripts.stream()
                    .filter(script -> affectedIds.contains(rootRelativePath(script.path)))
                    .toList();
            if (!affectedEntries.isEmpty()) {
                return affectedEntries;
            }
            // The file was never loaded (no dependency graph record) but it is a discovered
            // script: re-run that entry directly.
            return directEntry.map(List::of).orElseGet(List::of);
        }

        private void reloadEntryScript (Context ctx, ScriptContainer script){
            cleanupScriptEntry(script);
            script.preload();
            reportPreloadFailure(script);
            if (script.shouldRun()) {
                scriptExecutor.executeEntry(ctx, script, this.runtime.nodeRuntime(),
                        this.runtime.moduleSession());
            }
            recordExecution(script);
        }

        private void cleanupScriptEntry (ScriptContainer script){
            executionEntries.remove(script.id.toString());
            activePackListeners.removeIf(listener -> listener.scriptId().equals(script.id.toString()));
            scriptEventBridge.clearListeners(scriptType, script.id.toString());
            NekoNodeRuntime nodeRuntime = this.runtime.nodeRuntime();
            if (nodeRuntime != null) {
                nodeRuntime.timers().cancelScript(script.id.toString());
            }
            errorTracker.clear(script.id);
            errorTracker.clearByScriptPath(scriptType, rootRelativePath(script.path));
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

        private NekoModulePipelineCache currentModuleSession() {
            if (runtime.isEmpty() || runtime.moduleSession() == null) {
                throw new IllegalStateException("ScriptManager[" + scriptType.name + "] has no active module session");
            }
            return runtime.moduleSession();
        }

        // ---- Path resolution ----

        private Path resolveScriptPath (String filePath) throws IOException {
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
            // Also accept the physical directory form (nekojs/<type>_scripts/...): the command's
            // file argument is resolved against the scripts dir, so a user-typed root-relative
            // path must not double the directory segment.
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
            if (!Files.isRegularFile(target) || !preparationCache.filePolicy().isSupportedScriptFile(target)) {
                throw new IOException("Unsupported or missing script file: " + filePath);
            }
            return target;
        }

        private String rootRelativePath(Path path) {
            Path root = paths.root().toAbsolutePath().normalize();
            Path normalized = path.toAbsolutePath().normalize();
            return root.relativize(normalized).toString().replace('\\', '/');
        }

        private String displayScriptPath (Path path){
            return scriptType.name + "/" + ScriptTypeEnv.scriptsDir(scriptType).relativize(path).toString().replace('\\', '/');
        }

        // ---- Test scripts ----

        /// Runs a transactional reload and drains ready timers on the test runner or platform owner thread.
        public synchronized void runTestScripts () {
            if (scriptType != ScriptType.TEST) {
                throw new IllegalStateException("runTestScripts() can only be called on TEST ScriptManager");
            }
            ScriptLifecycleGate.Decision decision =
                    lifecycleGate.tryEnter(ScriptLifecycleGate.Operation.RELOAD);
            if (decision != ScriptLifecycleGate.Decision.EXECUTED) {
                throw reloadRejected(decision, "test-run");
            }
            try {
                doRunTestScripts();
            } finally {
                lifecycleGate.exit(ScriptLifecycleGate.Operation.RELOAD);
            }
        }

        private void doRunTestScripts () {
            ScriptTypeEnv.logger(scriptType).info("正在运行 TEST 脚本... — running test scripts");

            reloadScriptsTransactional();
            flushTestTimers();

            ScriptTypeEnv.logger(scriptType).info("TEST 脚本运行完毕 — test scripts finished");
        }

        private void flushTestTimers () {
            // Use one Context lock for the entire timer loop.
            RuntimeEnvironment env = this.runtime;
            NekoNodeRuntime nodeRuntime = env.nodeRuntime();
            Context context = env.context();
            if (nodeRuntime == null || context == null) return;
            // Bound the polling rounds even when an interval keeps scheduling work.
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

        // ---- Environment reset / close ----

        private void resetEnvironment () {
            RuntimeEnvironment oldEnvironment = this.runtime;
            try { releaseAll(this::fullReloadCleanup, this::closeBindings, () -> closeRuntimeResources(oldEnvironment)); }
            finally { this.runtime = RuntimeEnvironment.EMPTY; }
        }

        private void closeRuntimeResources (RuntimeEnvironment environment){
            NekoNodeRuntime oldRuntime = environment.nodeRuntime();
            Context oldContext = environment.context();
            // Every owned release runs even if a previous one fails. Context teardown precedes
            // stream flushing, and generation cleanup never closes the root-owned stores.
            releaseAll(
                    () -> { if (environment.globals() != null) environment.globals().close(); },
                    () -> { if (oldRuntime != null) oldRuntime.close(); },
                    () -> { if (oldContext != null) environmentFactory.discardEnvironmentBindings(oldContext, environment.moduleSession()); },
                    () -> { if (oldContext != null && defaultErrorTracker() != null) defaultErrorTracker().removeModuleViews(oldContext); },
                    () -> { if (oldContext != null) { ScriptContextRegistry.unbind(oldContext); CONTEXT_TO_MANAGER.remove(oldContext); } },
                    () -> { if (oldContext != null) closeOwnedContext(oldContext); },
                    () -> closeStreamQuietly(environment.outStream()),
                    () -> closeStreamQuietly(environment.errStream()),
                    () -> { if (environment.moduleSession() != null) environment.moduleSession().closeSession(); });
        }

        private static void closeOwnedContext(Context context) {
            synchronized (context) {
                try { context.close(); }
                catch (PolyglotException failure) {
                    // Graal rethrows the cancellation cause when closing an already terminated
                    // Context. This terminal notification is not an unperformed resource release.
                    if (!failure.isCancelled() && !ScriptExecutor.isContextTerminated(failure)) throw failure;
                }
            }
        }

        private void closeBindings() {
            if (packInstance != null) return;
            Set<Binding> bindings = Collections.newSetFromMap(new IdentityHashMap<>());
            bindings.addAll(pluginRuntime.bindings(scriptType).values());
            pluginRuntime.moduleBindings(scriptType).forEach(export -> bindings.add(export.binding()));
            releaseAll(bindings.stream().<Runnable>map(binding -> () -> binding.close(scriptType)).toArray(Runnable[]::new));
        }

        private void releaseAll(Runnable... releases) {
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

        /// Requests close before taking the lock so queued loads and reloads cannot start.
        /// Teardown discards the candidate before closing the active generation.
        /// Repeated calls after teardown have no effect.
        @Override
        public void close () {
            lifecycleGate.requestClose();
            interruptCandidateBestEffort();
            synchronized (this) {
                if (lifecycleGate.isClosed()) return;
                ScriptLifecycleGate.Decision decision =
                        lifecycleGate.tryEnter(ScriptLifecycleGate.Operation.CLOSE);
                if (decision != ScriptLifecycleGate.Decision.EXECUTED) {
                    // A nested close leaves the request pending. Retry after the lifecycle operation exits.
                    ScriptTypeEnv.logger(scriptType).warn(
                            "{} close deferred: another lifecycle operation is running on this thread; "
                                    + "it will fail at its cancellation point", scriptType.name);
                    return;
                }
                try {
                    releaseAll(() -> discardCandidate(this.candidateEnvironment), this::fullReloadCleanup,
                            this::closeBindings, () -> closeRuntimeResources(this.runtime));
                } finally {
                    this.runtime = RuntimeEnvironment.EMPTY;
                    lifecycleGate.markClosed();
                    lifecycleGate.exit(ScriptLifecycleGate.Operation.CLOSE);
                }
            }
        }

        /// Interrupts candidate evaluation if possible. The owner checks for close between
        /// scripts and before commit even if interruption fails.
        private void interruptCandidateBestEffort () {
            Context candidate = this.candidateContext;
            if (candidate == null) {
                return;
            }
            try {
                candidate.interrupt(Duration.ofSeconds(5));
            } catch (Throwable ignored) {
            }
        }

        // ---- Queries ----

        public boolean hasScripts () {
            return scripts != null && !scripts.isEmpty();
        }

        private ScriptEventRegistrar getScriptEventRegistrar () {
            return scriptEventBridge.scriptEventRegistrar();
        }

        public void flushReadyNodeTimers () {
            // Lock the Context from the same snapshot as the timer runtime.
            RuntimeEnvironment env = this.runtime;
            Context context = env.context();
            NekoNodeRuntime nodeRuntime = env.nodeRuntime();
            if (context != null && nodeRuntime != null) {
                synchronized (context) {
                    nodeRuntime.flushReadyTimers();
                }
            }
        }

        // ---- Context identity management (delegated to ScriptContextRegistry) ----

        /**
         * Returns the script type that owns the given context.
         */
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
