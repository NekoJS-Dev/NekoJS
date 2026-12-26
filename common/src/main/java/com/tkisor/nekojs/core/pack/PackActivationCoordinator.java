package com.tkisor.nekojs.core.pack;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.core.state.GenerationGlobals;
import com.tkisor.nekojs.script.ScriptContainer;
import com.tkisor.nekojs.script.ScriptManager;
import graal.graalvm.polyglot.Context;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.error.ScriptError;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.core.state.GlobalStateException;
import java.nio.file.Files;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;

/** Root-owned owner-thread batch; sources supply content and never activate contexts themselves. */
public final class PackActivationCoordinator implements AutoCloseable {
    private final BiFunction<ScriptType, ScriptPack, ScriptManager> create;
    private final Function<ScriptType, ScriptManager> legacy;
    private final Function<ScriptType, List<ScriptContainer>> discover;
    private final ScriptEventBridge events;
    private final IPluginRuntime plugins;
    private final List<CandidateDomainCollector> collectors;
    private final EnumMap<ScriptType, TypeState> types = new EnumMap<>(ScriptType.class);
    private final Set<ScriptType> managedTypes = ConcurrentHashMap.newKeySet();
    private final AtomicLong sourceEpoch = new AtomicLong();
    private final Object commitLock = new Object();
    private volatile boolean closing;
    private boolean startupEvaluated;
    private long nextActivation;
    private volatile Thread operationOwner;
    private final CopyOnWriteArrayList<ScriptManager> inFlight = new CopyOnWriteArrayList<>();
    private final Set<ScriptPackScope> pendingRevocations = EnumSet.noneOf(ScriptPackScope.class);
    private final Set<PreparedReload> deferredReloads = new LinkedHashSet<>();
    private final Set<ScriptManager> deferredRetirements = new LinkedHashSet<>();

    public PackActivationCoordinator(BiFunction<ScriptType, ScriptPack, ScriptManager> create,
            Function<ScriptType, ScriptManager> legacy, Function<ScriptType, List<ScriptContainer>> discover,
            ScriptEventBridge events, IPluginRuntime plugins, List<CandidateDomainCollector> collectors) {
        this.create = create;
        this.legacy = legacy;
        this.discover = discover;
        this.events = events;
        this.plugins = plugins;
        this.collectors = collectors;
    }

    public record Result(ScriptType type, boolean success, Map<String, String> affected,
                         Map<String, String> waiting, String failure,
                         ReloadFailureReport report, List<String> cleanupFailures) {
        public Result(ScriptType type, boolean success, Map<String, String> affected, Map<String, String> waiting, String failure) {
            this(type, success, affected, waiting, failure, null, List.of());
        }
        public Result {
            affected = Collections.unmodifiableMap(new LinkedHashMap<>(affected));
            waiting = Collections.unmodifiableMap(new LinkedHashMap<>(waiting));
            cleanupFailures = List.copyOf(cleanupFailures);
        }
    }

    public record View(String selector, String sourceInstance, long activation, String version,
                       String status, String reason) {}

    private static final class TypeState {
        final ScriptLifecycleGate gate = new ScriptLifecycleGate();
        final Map<String, Unit> active = new LinkedHashMap<>();
        Map<String, List<String>> dependencies = Map.of();
        Map<String, String> waiting = Map.of();
        boolean initialized;
    }

    private record Unit(ScriptPack source, ScriptManager manager, PackCapabilityBridge capabilities, long activation, String instance) {}

    public synchronized boolean handles(ScriptType type) {
        ScriptPackRegistry.get().refreshLocalPacks();
        return managesListeners(type) || ScriptPackRegistry.get().allPacks().stream()
                .anyMatch(pack -> pack.manifest().descriptor() != null && pack.manifest().descriptor().entries().containsKey(type));
    }

    /// Whether listener replacement must retain the other package owners of this type.
    public boolean managesListeners(ScriptType type) {
        return managedTypes.contains(type);
    }

    /** A legacy STARTUP boot also counts as the one loader initialization. */
    public synchronized void sealStartup() { startupEvaluated = true; }

    /** Null selector means a complete type replacement, including the legacy partition. */
    public synchronized Result reload(ScriptType type, String selector) {
        try (PreparedReload pending = prepareReload(type, selector)) {
            return pending.commit();
        }
    }

    public synchronized PreparedReload prepareReload(ScriptType type, String selector) {
        TypeState state = types.computeIfAbsent(type, ignored -> new TypeState());
        if (closing || operationOwner != null) {
            return rejected(type, state, "[NEKO-1017] Package runtime is closing or busy");
        }
        var decision = state.gate.tryEnter(ScriptLifecycleGate.Operation.RELOAD);
        if (decision != ScriptLifecycleGate.Decision.EXECUTED) {
            return rejected(type, state, "[NEKO-1017] Package operation rejected: " + decision);
        }
        operationOwner = Thread.currentThread();
        try {
            PreparedReload pending = prepare(type, selector, state);
            if (pending.batch != null) deferredReloads.add(pending);
            else state.gate.exit(ScriptLifecycleGate.Operation.RELOAD);
            return pending;
        } catch (RuntimeException | Error failure) {
            state.gate.exit(ScriptLifecycleGate.Operation.RELOAD);
            throw failure;
        } finally {
            leaveOperation();
        }
    }

    private PreparedReload rejected(ScriptType type, TypeState state, String message) {
        return rejected(new Result(type, false, Map.of(), state.waiting, message));
    }

    private PreparedReload rejected(Result result) { return new PreparedReload(null, result); }

    private PreparedReload prepare(ScriptType type, String selector, TypeState state) {
        var registry = ScriptPackRegistry.get();
        registry.refreshLocalPacks();
        long epoch = sourceEpoch.get();
        List<ScriptPack> sources = registry.allPacks();
        PackDependencyPlan plan = registry.dependencyPlan(type);
        Map<String, ScriptPack> managed = new LinkedHashMap<>();
        sources.stream().filter(pack -> pack.manifest().descriptor() != null && pack.manifest().descriptor().entries().containsKey(type))
                .forEach(pack -> managed.putIfAbsent(pack.selector(), pack));
        Map<String, String> affected = new LinkedHashMap<>();
        if (selector == null) {
            managed.keySet().forEach(key -> affected.put(key, "full type reload"));
            state.active.keySet().forEach(key -> affected.putIfAbsent(key, "previous activation"));
        } else {
            Set<String> selectable = new LinkedHashSet<>(managed.keySet());
            selectable.addAll(state.active.keySet());
            List<String> matches = selectable.stream().filter(key -> key.equalsIgnoreCase(selector)
                    || !selector.contains(":") && key.endsWith(":" + selector)).toList();
            if (matches.size() != 1) return rejected(new Result(type, false, Map.of(), state.waiting,
                    "selector is missing or ambiguous: " + selector));
            affected.put(matches.getFirst(), "requested package");
        }
        // A rejected selector must not switch a flat runtime to package routing.
        managedTypes.add(type);
        Map<String, List<String>> edges = new LinkedHashMap<>(state.dependencies);
        plan.dependencies().forEach((key, values) -> {
            var joined = new LinkedHashSet<>(edges.getOrDefault(key, List.of()));
            joined.addAll(values); edges.put(key, List.copyOf(joined));
        });
        boolean expanded;
        do {
            expanded = false;
            for (var edge : edges.entrySet()) {
                if (!managed.containsKey(edge.getKey()) && !state.active.containsKey(edge.getKey())) continue;
                if (!affected.containsKey(edge.getKey()) && edge.getValue().stream().anyMatch(affected::containsKey)) {
                    affected.put(edge.getKey(), "depends on a replaced provider"); expanded = true;
                }
            }
        } while (expanded);
        for (Unit previous : state.active.values()) {
            if (!affected.containsKey(previous.source().selector())) continue;
            if (sources.stream().noneMatch(source -> source.root().equals(previous.source().root())) && Files.isRegularFile(
                    previous.source().root().resolve(ScriptPackManifest.FILE_NAME))) {
                return rejected(new Result(type, false, Map.of(previous.source().selector(), "invalid discovered replacement"),
                        state.waiting, "existing package content or descriptor is invalid; healthy activation retained: " + previous.source().selector()));
            }
        }
        List<CandidateDomainCollector> domains = collectors.stream().filter(collector -> collector.scriptType() == type).toList();
        if (type == ScriptType.STARTUP && (state.initialized || startupEvaluated)) {
            return rejected(new Result(type, false, affected, state.waiting, "STARTUP package changes require a loader restart"));
        }
        var scripts = new PackScriptBatches(discover.apply(type));
        Map<String, String> waiting = new LinkedHashMap<>();
        if (selector != null) {
            state.waiting.forEach((key, reason) -> { if (!affected.containsKey(key)) waiting.put(key, reason); });
        }
        plan.blocked().forEach((key, reason) -> { if (managed.containsKey(key) && affected.containsKey(key)) waiting.put(key, reason); });
        Map<String, Unit> next = new LinkedHashMap<>(state.active);
        affected.keySet().forEach(next::remove);
        List<ScriptManager.PreparedPack> candidates = new ArrayList<>();
        List<PackCapabilityBridge> preparedBindings = new ArrayList<>();
        List<ScriptManager> newManagers = new ArrayList<>();
        List<String> cleanupFailures = new ArrayList<>();
        List<ScriptManager> managers = new ArrayList<>();
        try {
            plugins.fireBeforeScriptsLoaded(type);
            try {
                if (selector == null) {
                    ScriptManager manager = legacy.apply(type);
                    managers.add(manager);
                    inFlight.addIfAbsent(manager);
                    candidates.add(manager.preparePackCandidate(scripts.legacy(), context -> {}));
                }
                for (ScriptPack source : plan.ordered()) {
                    if (!managed.containsKey(source.selector()) || !affected.containsKey(source.selector())) continue;
                    String missingEntryProvider = plan.dependencies().getOrDefault(source.selector(), List.of()).stream()
                            .filter(managed::containsKey).filter(provider -> !next.containsKey(provider) || !next.get(provider).capabilities().live())
                            .findFirst().orElse(null);
                    if (missingEntryProvider != null) {
                        waiting.put(source.selector(), "waiting for provider activation " + missingEntryProvider);
                        continue;
                    }
                    String missing = missingCapability(type, source, sources, next);
                    if (missing != null) { waiting.put(source.selector(), missing); continue; }
                    Unit previous = state.active.get(source.selector());
                    String instance = registry.instanceKey(source);
                    boolean reuse = previous != null && previous.instance().equals(instance);
                    ScriptManager manager = reuse ? previous.manager() : create.apply(type, source);
                    managers.add(manager);
                    inFlight.addIfAbsent(manager);
                    if (!reuse) newManagers.add(manager);
                    long activation = ++nextActivation;
                    PackCapabilityBridge[] binding = new PackCapabilityBridge[1];
                    // A surviving activation must not keep unrelated, retired contexts alive.
                    Map<String, PackCapabilityBridge> providers = new LinkedHashMap<>();
                    for (String key : plan.dependencies().getOrDefault(source.selector(), List.of())) {
                        if (managed.containsKey(key)) providers.put(key, next.get(key).capabilities());
                    }
                    candidates.add(manager.preparePackCandidate(scripts.entries(source), context -> {
                        binding[0] = new PackCapabilityBridge(source, type, activation, context, provider -> {
                            ScriptPack resolved = PackDependencyPlan.providerFor(source, provider, sources);
                            return resolved == null ? null : providers.get(resolved.selector());
                        });
                        preparedBindings.add(binding[0]);
                        context.getBindings("js").putMember("Pack", binding[0]);
                    }));
                    for (String name : source.manifest().descriptor().capabilities(type).provides()) {
                        if (!binding[0].available(name)) throw new IllegalStateException("[NEKO-1017] Declared capability was not provided: " + source.selector() + "/" + name);
                    }
                    binding[0].seal();
                    Unit candidate = new Unit(source, manager, binding[0], activation, instance);
                    candidates.getLast().activationGuard(() -> !closing && providers.values().stream().allMatch(PackCapabilityBridge::live));
                    next.put(source.selector(), candidate);
                }
            } finally {
                plugins.fireAfterScriptsLoaded(type);
            }
            // Replacing an existing pack must not move it behind its siblings in a shared table.
            Map<String, Unit> ordered = new LinkedHashMap<>();
            for (var source : plan.ordered()) {
                if (next.containsKey(source.selector())) ordered.put(source.selector(), next.get(source.selector()));
            }
            next.forEach(ordered::putIfAbsent);
            return new PreparedReload(new ReloadBatch(type, state, epoch, plan, domains, affected, waiting,
                    ordered, candidates, preparedBindings, newManagers, managers, cleanupFailures), null);
        } catch (Throwable failure) {
            abortPreparation(candidates, preparedBindings, newManagers, managers, cleanupFailures);
            return rejected(failed(type, state, affected, cleanupFailures,
                    ReloadPhase.EXECUTION, failure));
        }
    }

    private record ReloadBatch(ScriptType type, TypeState state, long epoch, PackDependencyPlan plan,
            List<CandidateDomainCollector> domains, Map<String, String> affected, Map<String, String> waiting,
            Map<String, Unit> next, List<ScriptManager.PreparedPack> candidates,
            List<PackCapabilityBridge> preparedBindings, List<ScriptManager> newManagers,
            List<ScriptManager> managers, List<String> cleanupFailures) {
    }

    public final class PreparedReload implements AutoCloseable {
        private final ReloadBatch batch;
        private Result result;
        private boolean finished;

        private PreparedReload(ReloadBatch batch, Result result) {
            this.batch = batch;
            this.result = result;
        }

        public void dispatch(EventBusJS<?, ?> bus, Object event, Object key) {
            synchronized (PackActivationCoordinator.this) {
                if (finished) throw new IllegalStateException("[NEKO-1017] Package candidate is closed");
                if (batch == null) throw new IllegalStateException(result.failure());
                if (operationOwner != null) throw new IllegalStateException("[NEKO-1017] Package runtime is busy");
                operationOwner = Thread.currentThread();
                try {
                    assertEpoch(batch.epoch(), batch.candidates());
                    var listeners = batch.candidates().stream()
                            .flatMap(candidate -> candidate.listeners().stream())
                            .filter(listener -> listener.owner() == bus && listener.matchesCollectionKey(key))
                            .sorted(Comparator.comparing((EventBusJS.PendingListener listener) -> !listener.matchesCollectionKey(null))
                                    .thenComparingInt(listener -> -listener.priority()))
                            .toList();
                    for (var listener : listeners) {
                        listener.executeForCollection(event);
                    }
                } finally {
                    leaveOperation();
                }
            }
        }

        public boolean prepared() { return batch != null; }

        public Result commit() {
            synchronized (PackActivationCoordinator.this) {
                if (result != null) return result;
                if (finished || operationOwner != null) throw new IllegalStateException("[NEKO-1017] Package candidate cannot commit");
                operationOwner = Thread.currentThread();
                try {
                    result = publish(batch);
                    return result;
                } finally {
                    release();
                    leaveOperation();
                }
            }
        }

        private void release() {
            finished = true;
            deferredReloads.remove(this);
            inFlight.removeAll(batch.managers());
            batch.state().gate.exit(ScriptLifecycleGate.Operation.RELOAD);
        }

        @Override
        public void close() {
            synchronized (PackActivationCoordinator.this) {
                if (finished || batch == null) return;
                try {
                    abortPreparation(batch.candidates(), batch.preparedBindings(), batch.newManagers(),
                            batch.managers(), batch.cleanupFailures());
                } finally {
                    release();
                }
            }
        }
    }

    private void leaveOperation() {
        operationOwner = null;
        for (ScriptPackScope scope : List.copyOf(pendingRevocations)) stopScope(scope);
        pendingRevocations.clear();
    }

    private Result publish(ReloadBatch batch) {
        var type = batch.type();
        var state = batch.state();
        var epoch = batch.epoch();
        var plan = batch.plan();
        var domains = batch.domains();
        var affected = batch.affected();
        var waiting = batch.waiting();
        var next = batch.next();
        var candidates = batch.candidates();
        var cleanupFailures = batch.cleanupFailures();
        List<Unit> previous = List.copyOf(state.active.values());
        // A disable or removal can have no replacement context to host the domain plans.
        List<CandidateStatePlan> detached = new ArrayList<>();
        ScriptEventBridge.ListenerBatch listenerBatch = null;
        boolean published = false;
        var phase = ReloadPhase.DOMAIN_PLAN;
        try {
            assertEpoch(epoch, candidates);
            if (!domains.isEmpty()) {
                List<ScriptManager> participants = new ArrayList<>();
                participants.add(legacy.apply(type));
                next.values().forEach(unit -> participants.add(unit.manager()));
                var merged = mergedHandle(type, participants, candidates,
                        candidates.isEmpty() ? detached::add : candidates.getFirst().globals()::addPlan);
                for (var domain : domains) {
                    if (candidates.isEmpty()) domain.reconcileAfterRemoval(merged);
                    else domain.collect(merged);
                }
            }
            List<GenerationGlobals> globals = candidates.stream().map(ScriptManager.PreparedPack::globals).toList();
            phase = ReloadPhase.STATE_PLAN;
            GenerationGlobals.preflightBatch(globals);
            for (var domain : detached) domain.preflight();
            assertEpoch(epoch, candidates);
            Set<Context> old = new LinkedHashSet<>();
            for (var candidate : candidates) if (candidate.previousContext() != null) old.add(candidate.previousContext());
            for (String key : affected.keySet()) {
                Unit replaced = state.active.get(key);
                if (replaced != null && (!next.containsKey(key) || replaced.manager() != next.get(key).manager())) {
                    // A removal contributes no pending listeners, but its old route still joins the switch.
                    old.add(replaced.capabilities().contextForOwner());
                }
            }
            List<EventBusJS.PendingListener> pending = candidates.stream().flatMap(candidate -> candidate.listeners().stream()).toList();
            phase = ReloadPhase.EVENT_PLAN;
            listenerBatch = events.preparePackListeners(type, pending, old);
            for (var candidate : candidates) candidate.publishMetadata();
            phase = ReloadPhase.COMMIT;
            synchronized (commitLock) {
                assertEpoch(epoch, candidates);
                GenerationGlobals.publishBatch(globals);
                for (var domain : detached) domain.publish();
                // The write sets are irreversible. Only retire old owners from here on.
                published = true;
                for (var candidate : candidates) candidate.commitRoute();
                for (Unit unit : previous) {
                    if (affected.containsKey(unit.source().selector())) unit.capabilities().invalidate();
                }
                state.active.clear(); state.active.putAll(next);
                // The on-disk descriptors of surviving activations may have changed since
                // they were loaded. Keep their actual edges for subsequent invalidation.
                Map<String, List<String>> dependencies = new LinkedHashMap<>(plan.dependencies());
                for (var unit : previous) {
                    String key = unit.source().selector();
                    if (!affected.containsKey(key)) dependencies.put(key, state.dependencies.getOrDefault(key, List.of()));
                }
                state.dependencies = dependencies;
                state.waiting = Map.copyOf(waiting);
                state.initialized = true;
                listenerBatch.finish();
            }
            globals.forEach(GenerationGlobals::finishPublishedPlans);
            GenerationGlobals.finishPlans(detached);
        } catch (Throwable failure) {
            if (published) {
                NekoJS.LOGGER.error("[NEKO-1022] Package post-commit processing failed after publication, type={}", type, failure);
                throw failure;
            }
            if (listenerBatch != null) {
                try { listenerBatch.rollback(); } catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            }
            abortPreparation(candidates, batch.preparedBindings(), batch.newManagers(), batch.managers(), cleanupFailures);
            return failed(type, state, affected, cleanupFailures, phase, failure);
        } finally {
            for (var domain : detached.reversed()) closeResource(domain::discard, cleanupFailures);
            if (published) {
                releaseCandidates(candidates, batch.managers(), cleanupFailures);
                for (Unit unit : previous.reversed()) {
                    String key = unit.source().selector();
                    if (affected.containsKey(key) && (!next.containsKey(key) || unit.manager() != next.get(key).manager())) {
                        closeResource(unit.manager(), cleanupFailures);
                    }
                }
            }
        }
        return new Result(type, true, affected, waiting, null, null, cleanupFailures);
    }

    private void abortPreparation(List<ScriptManager.PreparedPack> candidates, List<PackCapabilityBridge> bindings,
            List<ScriptManager> newManagers, List<ScriptManager> managers, List<String> failures) {
        bindings.forEach(PackCapabilityBridge::invalidate);
        releaseCandidates(candidates, managers, failures);
        for (int index = newManagers.size() - 1; index >= 0; index--) closeResource(newManagers.get(index), failures);
        inFlight.removeAll(managers);
    }

    private void retireRemoved(ScriptManager manager, List<String> failures) {
        if (inFlight.contains(manager)) {
            // A reused manager holds its lifecycle gate until its prepared candidate is released.
            deferredRetirements.add(manager);
            manager.requestPackClose(true);
        } else {
            closeResource(manager, failures);
        }
    }

    private void releaseCandidates(List<ScriptManager.PreparedPack> candidates, List<ScriptManager> managers,
            List<String> failures) {
        for (var candidate : candidates.reversed()) closeResource(candidate, failures);
        for (var manager : managers.reversed()) {
            if (deferredRetirements.remove(manager)) closeResource(manager, failures);
        }
    }

    private Result failed(ScriptType type, TypeState state, Map<String, String> affected,
            List<String> cleanupFailures, ReloadPhase phase, Throwable failure) {
        String domain = failure instanceof GlobalStateException stateFailure
                ? stateFailure.domain() + ": " : "";
        var report = failure instanceof NekoReloadException reloadFailure ? reloadFailure.report()
                : new ReloadFailureReport(type, nextActivation, phase, null,
                        "PackActivation[" + type.name + "]", domain.isEmpty() ? "package-activation" : domain.substring(0, domain.length() - 2), failure);
        return new Result(type, false, affected, state.waiting, domain + failure, report, cleanupFailures);
    }

    private static void closeResource(AutoCloseable resource, List<String> failures) {
        try { resource.close(); }
        catch (Throwable failure) {
            failures.add(failure.toString());
            NekoJS.LOGGER.error("[NEKO-1017] Package resource release failed; remaining resources continue closing", failure);
        }
    }

    private static String missingCapability(ScriptType type, ScriptPack source, List<ScriptPack> sources, Map<String, Unit> active) {
        for (var requirement : source.manifest().descriptor().capabilities(type).requires().entrySet()) {
            ScriptPack provider = PackDependencyPlan.providerFor(source, requirement.getKey(), sources);
            Unit unit = provider == null ? null : active.get(provider.selector());
            for (String name : requirement.getValue()) {
                if (unit == null || !unit.capabilities().available(name)) return "waiting for capability " + requirement.getKey() + "/" + name;
            }
        }
        return null;
    }

    private void assertEpoch(long epoch, List<ScriptManager.PreparedPack> candidates) {
        if (closing || epoch != sourceEpoch.get()) throw new IllegalStateException("[NEKO-1017] Package source session changed before commit");
        candidates.forEach(ScriptManager.PreparedPack::assertCanCommit);
    }

    private static CandidateDomainCollector.Handle mergedHandle(ScriptType type, List<ScriptManager> participants,
            List<ScriptManager.PreparedPack> candidates, Consumer<CandidateStatePlan> plans) {
        var replacements = new LinkedHashMap<ScriptManager, ScriptManager.PreparedPack>();
        candidates.forEach(candidate -> replacements.put(candidate.owner(), candidate));
        var contexts = participants.stream().map(manager -> replacements.containsKey(manager)
                ? replacements.get(manager).context() : manager.activeContextForPackOwner())
                .filter(Objects::nonNull).toList();
        return new CandidateDomainCollector.Handle() {
            public Context candidateContext() { return candidates.isEmpty() ? null : candidates.getFirst().context(); }
            public List<Context> candidateContexts() { return candidates.stream().map(ScriptManager.PreparedPack::context).toList(); }
            public List<Context> participantContexts() { return contexts; }
            public ScriptType scriptType() { return type; }
            public List<EventBusJS.PendingListener> listenersOf(EventBusJS<?, ?> bus) {
                if (bus.canDispatch()) throw new UnsupportedOperationException("[NEKO-1017] Domain collection requires a non-dispatch bus");
                List<EventBusJS.PendingListener> listeners = new ArrayList<>();
                for (var manager : participants) {
                    var candidate = replacements.get(manager);
                    if (candidate != null) {
                        listeners.addAll(candidate.collectionHandle().listenersOf(bus));
                    } else {
                        // Retained declarations participate in collection only. Their active
                        // tokens must never be re-registered or included in the route switch.
                        for (var listener : manager.activeListenersForPackOwner()) {
                            if (listener.owner() == bus && listener.isActive()) listeners.add(listener);
                        }
                    }
                }
                listeners.sort((left, right) -> -Byte.compare(left.priority(), right.priority()));
                return List.copyOf(listeners);
            }
            public void execute(EventBusJS.PendingListener listener, Object event) {
                ScriptManager.collectDomainDeclaration(listener, event);
            }
            public void registerPlan(CandidateStatePlan plan) { plans.accept(plan); }
        };
    }

    public synchronized List<View> views(ScriptType type) {
        TypeState state = types.get(type);
        if (state == null) return List.of();
        List<View> result = new ArrayList<>();
        state.active.values().forEach(unit -> result.add(new View(unit.source().selector(), unit.instance(),
                unit.activation(), unit.source().version(), unit.manager().isActiveFailed() ? "FAILED" : "ACTIVE", null)));
        state.waiting.forEach((key, reason) -> { if (!state.active.containsKey(key)) result.add(new View(key, null, 0, null, "WAITING", reason)); });
        return List.copyOf(result);
    }

    public synchronized List<PackScriptView> entryViews(ScriptType type) {
        TypeState state = types.get(type);
        return state == null ? List.of() : state.active.values().stream().flatMap(unit -> unit.manager().packRuntimeView().entries().stream()).toList();
    }

    public synchronized List<ScriptError> errors() {
        return types.values().stream().flatMap(state -> state.active.values().stream())
                .flatMap(unit -> unit.manager().packErrors().stream()).toList();
    }

    public void sourcesRevoked(ScriptPackScope scope) {
        synchronized (commitLock) { sourceEpoch.incrementAndGet(); }
        if (!isOwnerOperation()) inFlight.forEach(ScriptManager::cancelPackCandidate);
        synchronized (this) {
            if (isOwnerOperation()) {
                pendingRevocations.add(scope);
                for (var state : types.values()) {
                    Set<String> stopped = stoppedByScope(state, scope);
                    state.active.forEach((key, unit) -> { if (stopped.contains(key)) unit.capabilities().invalidate(); });
                }
                return;
            }
            stopScope(scope);
        }
    }

    private void stopScope(ScriptPackScope scope) {
        List<String> failures = new ArrayList<>();
        for (var entry : types.entrySet()) {
            var state = entry.getValue();
            Set<String> stopped = stoppedByScope(state, scope);
            List<Unit> units = new ArrayList<>(state.active.values());
            units.stream().filter(unit -> stopped.contains(unit.source().selector())).forEach(unit -> unit.capabilities().invalidate());
            for (int index = units.size() - 1; index >= 0; index--) {
                Unit unit = units.get(index);
                if (stopped.contains(unit.source().selector())) {
                    state.active.remove(unit.source().selector());
                    retireRemoved(unit.manager(), failures);
                }
            }
            if (!stopped.isEmpty()) reconcileDomains(entry.getKey(), state, failures);
        }
    }

    private static Set<String> stoppedByScope(TypeState state, ScriptPackScope scope) {
        Set<String> stopped = new LinkedHashSet<>();
        state.active.forEach((key, unit) -> { if (unit.source().scope() == scope) stopped.add(key); });
        boolean changed;
        do {
            changed = false;
            for (var edge : state.dependencies.entrySet()) if (!stopped.contains(edge.getKey())
                    && edge.getValue().stream().anyMatch(stopped::contains)) changed |= stopped.add(edge.getKey());
        } while (changed);
        return stopped;
    }

    public synchronized void flushTimers(ScriptType type) {
        TypeState state = types.get(type);
        if (state == null || closing) return;
        Set<String> stopped = new LinkedHashSet<>();
        state.active.forEach((key, unit) -> { if (!unit.capabilities().live()) stopped.add(key); });
        if (!stopped.isEmpty()) {
            List<String> failures = new ArrayList<>();
            Map<String, String> waiting = new LinkedHashMap<>(state.waiting);
            List<Unit> units = new ArrayList<>(state.active.values());
            units.stream().filter(unit -> stopped.contains(unit.source().selector())).forEach(unit -> unit.capabilities().invalidate());
            for (int index = units.size() - 1; index >= 0; index--) {
                Unit unit = units.get(index);
                if (!stopped.contains(unit.source().selector())) continue;
                String reason = unit.manager().isActiveFailed() ? "provider activation failed; explicit reload required"
                        : "waiting for a healthy provider activation";
                waiting.put(unit.source().selector(), reason);
                state.active.remove(unit.source().selector());
                retireRemoved(unit.manager(), failures);
            }
            state.waiting = Map.copyOf(waiting);
            reconcileDomains(type, state, failures);
        }
        for (Unit unit : List.copyOf(state.active.values())) unit.manager().flushReadyNodeTimers();
    }

    private void reconcileDomains(ScriptType type, TypeState state, List<String> failures) {
        Thread previousOwner = operationOwner;
        operationOwner = Thread.currentThread();
        try {
            List<ScriptManager> survivors = new ArrayList<>();
            survivors.add(legacy.apply(type));
            state.active.values().forEach(unit -> survivors.add(unit.manager()));
            for (var collector : collectors) {
                if (collector.scriptType() != type) continue;
                try { publishReconciledDomain(type, collector, survivors); }
                catch (Throwable failure) {
                    if (closing) return;
                    failures.add(failure.toString());
                    NekoJS.LOGGER.error(
                            "[NEKO-1017] Package contribution reconciliation failed; withdrawing the domain until explicit reload: domain={}",
                            collector.domain(), failure);
                    try { publishReconciledDomain(type, collector, List.of()); }
                    catch (Throwable cleanup) {
                        failures.add(cleanup.toString());
                        NekoJS.LOGGER.error(
                                "[NEKO-1017] Package domain withdrawal failed; domain resources require recovery: domain={}", collector.domain(), cleanup);
                    }
                }
            }
        } finally {
            operationOwner = previousOwner;
            if (previousOwner == null && !closing && !pendingRevocations.isEmpty()) {
                var pending = List.copyOf(pendingRevocations);
                pendingRevocations.clear();
                pending.forEach(this::stopScope);
            }
        }
    }

    private void publishReconciledDomain(ScriptType type, CandidateDomainCollector collector, List<ScriptManager> managers) {
        long epoch = sourceEpoch.get();
        List<CandidateStatePlan> plans = new ArrayList<>();
        var handle = mergedHandle(type, managers, List.of(), plans::add);
        try {
            collector.reconcileAfterRemoval(handle);
            for (var plan : plans) plan.preflight();
            synchronized (commitLock) {
                if (closing || epoch != sourceEpoch.get()) throw new IllegalStateException("[NEKO-1017] Domain reconciliation was preempted by source teardown");
                for (var plan : plans) plan.publish();
            }
            GenerationGlobals.finishPlans(plans);
        } finally {
            List<String> failures = new ArrayList<>();
            for (int index = plans.size() - 1; index >= 0; index--) closeResource(plans.get(index)::discard, failures);
        }
    }

    @Override
    public void close() {
        requestClose();
        if (isOwnerOperation()) return;
        synchronized (this) {
            List<String> failures = new ArrayList<>();
            for (var pending : List.copyOf(deferredReloads)) closeResource(pending, failures);
            for (var state : types.values()) {
                List<Unit> units = new ArrayList<>(state.active.values());
                units.forEach(unit -> unit.capabilities().invalidate());
                for (int index = units.size() - 1; index >= 0; index--) closeResource(units.get(index).manager(), failures);
                state.active.clear();
            }
            types.clear();
            if (!failures.isEmpty()) throw new IllegalStateException("[NEKO-1017] Package runtime closed with resource release failures: " + failures);
        }
    }

    public boolean isOwnerOperation() { return operationOwner == Thread.currentThread(); }

    public void requestClose() {
        synchronized (commitLock) { closing = true; sourceEpoch.incrementAndGet(); }
        boolean interrupt = !isOwnerOperation();
        inFlight.forEach(manager -> manager.requestPackClose(interrupt));
    }
}
