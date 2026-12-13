package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.probe.backend.typescript.TypeScriptProbeBackend;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.EventCallSignature;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.api.event.CancellableEventBus;
import com.tkisor.nekojs.api.event.EventBus;
import com.tkisor.nekojs.api.event.EventListenerToken;
import com.tkisor.nekojs.api.event.DispatchCancellableEventBus;
import com.tkisor.nekojs.api.event.DispatchEventBus;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.eventbus.CancellableEventBusImpl;
import com.tkisor.nekojs.eventbus.CommonPriority;
import com.tkisor.nekojs.eventbus.dispatch.DispatchCancellableEventBusImpl;
import com.tkisor.nekojs.eventbus.dispatch.DispatchEventBusImpl;
import com.tkisor.nekojs.eventbus.EventBusImpl;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import com.tkisor.nekojs.eventbus.EventBusBase;
import graal.graalvm.polyglot.PolyglotException;
import org.jetbrains.annotations.ApiStatus;

/// Scripts register listeners by calling the bus, for example `ServerEvents.tickPre(listener)`.
/// Dispatch buses route by key. On cancellable buses a listener can return `true` to cancel.
///
/// Callbacks run on the posting thread. Post on the owning thread (server tick or client
/// render); hand off network events first. Normal dispatch skips dead generations and
/// uncommitted candidates. Managed callbacks must not reenter load or reload.
///
/// @author ZZZank
public class EventBusJS<EVENT, KEY> implements ProxyExecutable {
    private static Predicate<Class<?>> externalCancellabilityPredicate = c -> false;

    /** Explicit callable declarations; an empty list retains the ordinary event handler signature. */
    public List<EventCallSignature> callSignatures() {
        return List.of();
    }

    /**
     * Sets the external cancellability predicate used by {@link #of(Class)} to decide whether to create
     * a cancellable bus by default. Passing {@code null} treats all events as non-cancellable.
     */
    public static void setExternalCancellabilityPredicate(Predicate<Class<?>> predicate) {
        externalCancellabilityPredicate = predicate == null ? c -> false : predicate;
    }

    /** Creates an event bus whose cancellability is determined by {@link #eventCancellability(Class)}. */
    public static <E, K> EventBusJS<E, K> of(Class<E> eventType) {
        return of(eventType, eventCancellability(eventType));
    }

    /** Creates an event bus with explicit cancellability (non-dispatching). */
    public static <E, K> EventBusJS<E, K> of(Class<E> eventType, boolean cancellable) {
        return of(eventType, cancellable, null);
    }

    /**
     * Creates an event bus with explicit cancellability and an optional dispatch key descriptor.
     * When {@code dispatchKey} is provided, returns a bus that dispatches by key.
     */
    public static <E, K> EventBusJS<E, K> of(
        Class<E> eventType,
        boolean cancellable,
        @Nullable DispatchKey<E, K> dispatchKey
    ) {
        EventBus<E> bus;
        if (cancellable) {
            bus = dispatchKey != null
                ? DispatchCancellableEventBus.create(eventType, dispatchKey)
                : CancellableEventBus.create(eventType);
        } else {
            bus = dispatchKey != null
                ? DispatchEventBus.create(eventType, dispatchKey)
                : EventBus.create(eventType);
        }
        return new EventBusJS<>(bus);
    }

    /** Checks whether an event class is cancellable (returns false if no external predicate is set). */
    public static boolean eventCancellability(Class<?> c) {
        return externalCancellabilityPredicate.test(c);
    }

    private final EventBus<EVENT> bus;
    private final ThreadLocal<Boolean> collectionDispatch = new ThreadLocal<>();
    private final ThreadLocal<boolean[]> checkedDispatch = new ThreadLocal<>();
    /// Cleanup uses the registering script's type and ID.
    private final Map<ScriptType, List<ScriptEventListenerToken<EVENT>>> tokensByType;
    /// The bound type guards against rebinding; it does not filter listeners.
    private ScriptType scriptType;
    private String groupName;
    private String eventName;

    /** Constructs a handle wrapping the underlying bus. {@code bus} must not be null. */
    public EventBusJS(EventBus<EVENT> bus) {
        this.bus = Objects.requireNonNull(bus);
        this.tokensByType = new ConcurrentHashMap<>();
    }

    /** Returns whether the underlying bus is cancellable. */
    public boolean canCancel() {
        return bus instanceof CancellableEventBus<?>;
    }

    /** Returns whether the underlying bus supports key-based dispatching. */
    public boolean canDispatch() {
        return bus instanceof DispatchEventBus<?, ?>;
    }

    /**
     * Returns whether at least one listener is registered. Allows probe and other expensive event
     * emitters to skip event object construction and reflection when no listeners exist.
     *
     * <p>Checks both the JavaScript token mirror and the underlying bus to account for direct Java listeners.
     */
    public boolean hasListeners() {
        for (List<ScriptEventListenerToken<EVENT>> list : tokensByType.values()) {
            if (!list.isEmpty()) return true;
        }
        if (bus instanceof DispatchEventBusImpl<?, ?> dispatch) return !dispatch.isEmpty();
        if (bus instanceof DispatchCancellableEventBusImpl<?, ?> dispatch) return !dispatch.isEmpty();
        if (bus instanceof EventBusBase<?, ?> base) return !base.isEmpty();
        // Unknown custom EventBus implementations cannot be queried for direct Java listeners,
        // so treat them as potentially non-empty to avoid dropping events.
        return true;
    }

    @ApiStatus.Internal
    public final boolean hasStableModuleListeners(ScriptType type) {
        var listeners = tokensByType.get(type);
        if (listeners == null) return false;
        for (var listener : listeners) {
            if (listener.stableModule() && !ScriptManager.isCandidateContext(listener.context())
                    && !ScriptManager.isContextDead(listener.context())) return true;
        }
        return false;
    }

    @ApiStatus.Internal
    public final void postStableModuleNotification(EVENT event, ScriptType type) {
        if (!(bus instanceof EventBusImpl<EVENT> simple)) {
            throw new IllegalStateException("[NEKO-4057] Stable notification selection requires a non-cancellable, non-dispatch bus");
        }
        var selected = stableModuleTokens(type);
        if (selected.isEmpty()) return;
        postSelected(() -> {
            simple.postSelected(event, selected);
            return false;
        });
    }

    @ApiStatus.Internal
    @SuppressWarnings("unchecked")
    public final void postStableModuleNotification(EVENT event, KEY key, ScriptType type) {
        if (!(bus instanceof DispatchEventBusImpl<?, ?>)) {
            throw new IllegalStateException("[NEKO-4057] Stable keyed notification selection requires a non-cancellable dispatch bus");
        }
        var dispatch = (DispatchEventBusImpl<EVENT, KEY>) bus;
        var selected = stableModuleTokens(type);
        if (selected.isEmpty()) return;
        postSelected(() -> {
            dispatch.postSelected(event, key, selected);
            return false;
        });
    }

    @ApiStatus.Internal
    public final boolean postStableModuleCancellable(EVENT event, ScriptType type) {
        if (!(bus instanceof CancellableEventBusImpl<EVENT> cancellable)) {
            throw new IllegalStateException("[NEKO-4057] Stable cancellation selection requires a non-dispatch cancellable bus");
        }
        var selected = stableModuleTokens(type);
        return !selected.isEmpty() && postSelected(() -> cancellable.postSelected(event, selected));
    }

    @ApiStatus.Internal
    @SuppressWarnings("unchecked")
    public final boolean postStableModuleCancellable(EVENT event, KEY key, ScriptType type) {
        if (!(bus instanceof DispatchCancellableEventBusImpl<?, ?>)) {
            throw new IllegalStateException("[NEKO-4057] Stable keyed cancellation selection requires a dispatch cancellable bus");
        }
        var cancellable = (DispatchCancellableEventBusImpl<EVENT, KEY>) bus;
        var selected = stableModuleTokens(type);
        return !selected.isEmpty() && postSelected(() -> cancellable.postSelected(event, key, selected));
    }

    @ApiStatus.Internal
    public final boolean postWithStableModuleCancellation(EVENT event, ScriptType type) {
        if (!(bus instanceof CancellableEventBusImpl<EVENT> cancellable)) {
            throw new IllegalStateException("[NEKO-4057] Stable cancellation requires a non-dispatch cancellable bus");
        }
        var cancellers = stableModuleTokens(type);
        return postSelected(() -> cancellable.postWithCancellationFrom(event, cancellers));
    }

    @ApiStatus.Internal
    @SuppressWarnings("unchecked")
    public final void postIgnoringCancellation(EVENT event, KEY key) {
        if (!(bus instanceof DispatchCancellableEventBusImpl<?, ?>)) {
            throw new IllegalStateException("[NEKO-4057] A keyed notification requires a dispatch cancellable bus");
        }
        var cancellable = (DispatchCancellableEventBusImpl<EVENT, KEY>) bus;
        postSelected(() -> {
            cancellable.postIgnoringCancellation(event, key);
            return false;
        });
    }

    private Set<EventListenerToken<EVENT>> stableModuleTokens(ScriptType type) {
        var listeners = tokensByType.get(type);
        if (listeners == null) return Set.of();
        Set<EventListenerToken<EVENT>> selected = new HashSet<>();
        for (var listener : listeners) {
            if (listener.stableModule() && !ScriptManager.isCandidateContext(listener.context())
                    && !ScriptManager.isContextDead(listener.context())) selected.add(listener.token());
        }
        return selected;
    }

    private boolean postSelected(BooleanSupplier dispatch) {
        Boolean previous = collectionDispatch.get();
        collectionDispatch.set(false);
        try {
            return dispatch.getAsBoolean();
        } catch (Exception e) {
            markCheckedDispatchFailed();
            NekoJS.LOGGER.error("[NEKO-4057] Stable event dispatch failed for {}.{}", groupName, eventName, e);
            return false;
        } finally {
            restoreDispatchMode(previous);
        }
    }

    /** Returns the underlying Java event bus. */
    public EventBus<EVENT> bus() {
        return bus;
    }

    /** Returns the event class handled by this bus. */
    public Class<EVENT> eventType() {
        return bus.eventType();
    }

    /** Sets group and event name metadata. Called during registration; scripts should not call this. */
    public void metadata(String groupName, String eventName) {
        this.groupName = groupName;
        this.eventName = eventName;
    }

    /** Returns the event group name (e.g. "PlayerEvents"). */
    public String groupName() {
        return groupName;
    }

    /** Returns the event name (e.g. "chat"). */
    public String eventName() {
        return eventName;
    }

    /** Returns the bound {@link ScriptType}, or {@code null} if not yet bound. */
    public ScriptType scriptType() {
        return scriptType;
    }

    /**
     * Binds this bus to a {@link ScriptType}. Throws {@link IllegalStateException} if already bound to
     * a different type.
     */
    public void scriptType(ScriptType scriptType) {
        if (this.scriptType != null && this.scriptType != scriptType) {
            throw new IllegalStateException("Event bus script type is already " + this.scriptType + ": " + bus.eventType().getName());
        }
        this.scriptType = Objects.requireNonNull(scriptType, "scriptType");
    }

    /** Unregisters all JavaScript listeners for the specified {@link ScriptType}. */
    public void clearTokens(ScriptType type) {
        List<ScriptEventListenerToken<EVENT>> tokens = tokensByType.remove(type);
        if (tokens == null) return;
        for (var token : tokens) {
            bus.unregister(token.token());
        }
    }

    /// Removes all listeners for the given script ID and type. Ignores null or blank IDs.
    public void clearTokens(ScriptType type, String scriptId) {
        if (scriptId == null || scriptId.isBlank()) return;
        // Remove empty buckets atomically with respect to token insertion for the same type.
        List<ScriptEventListenerToken<EVENT>> removed = new ArrayList<>();
        tokensByType.compute(type, (ignored, tokens) -> {
            if (tokens == null) return null;
            List<ScriptEventListenerToken<EVENT>> kept = null;
            for (ScriptEventListenerToken<EVENT> token : tokens) {
                if (scriptId.equals(token.scriptId())) {
                    removed.add(token);
                } else {
                    if (kept == null) kept = new ArrayList<>();
                    kept.add(token);
                }
            }
            if (removed.isEmpty()) return tokens;
            return kept == null ? null : new CopyOnWriteArrayList<>(kept);
        });
        // Unregister outside the map lock because callbacks can reenter the bus.
        for (ScriptEventListenerToken<EVENT> token : removed) {
            bus.unregister(token.token());
        }
    }

    /// Removes all listeners of this type whose source script ID starts with the given
    /// pack prefix. Ignores null or blank prefixes.
    public void clearTokensByPrefix(ScriptType type, String scriptIdPrefix) {
        if (scriptIdPrefix == null || scriptIdPrefix.isBlank()) return;
        List<ScriptEventListenerToken<EVENT>> removed = new ArrayList<>();
        tokensByType.compute(type, (ignored, tokens) -> {
            if (tokens == null) return null;
            List<ScriptEventListenerToken<EVENT>> kept = null;
            for (ScriptEventListenerToken<EVENT> token : tokens) {
                if (token.scriptId() != null && token.scriptId().startsWith(scriptIdPrefix)) {
                    removed.add(token);
                } else {
                    if (kept == null) kept = new ArrayList<>();
                    kept.add(token);
                }
            }
            if (removed.isEmpty()) return tokens;
            return kept == null ? null : new CopyOnWriteArrayList<>(kept);
        });
        for (ScriptEventListenerToken<EVENT> token : removed) {
            bus.unregister(token.token());
        }
    }

    /** Dispatches active collection callbacks in bus order and propagates failures to the batch owner. */
    public boolean postForCollection(EVENT event) {
        Boolean previous = collectionDispatch.get();
        collectionDispatch.set(true);
        try {
            return this.bus.post(event);
        } finally {
            restoreDispatchMode(previous);
        }
    }

    private void restoreDispatchMode(Boolean previous) {
        if (previous == null) collectionDispatch.remove();
        else collectionDispatch.set(previous);
    }

    /**
     * Dispatches normally and returns success rather than cancellation. Reported listener failures
     * do not stop later listeners; nested checked dispatches have independent outcomes.
     */
    public boolean postChecked(EVENT event) {
        boolean[] previous = checkedDispatch.get();
        boolean[] outcome = {true};
        checkedDispatch.set(outcome);
        try {
            post(event);
            return outcome[0];
        } finally {
            if (previous == null) checkedDispatch.remove();
            else checkedDispatch.set(previous);
        }
    }

    private void markCheckedDispatchFailed() {
        boolean[] outcome = checkedDispatch.get();
        if (outcome != null) outcome[0] = false;
    }

    /** Dispatches a normal event, reports callback failures, and returns its cancellation result. */
    public boolean post(EVENT event) {
        Boolean previous = collectionDispatch.get();
        collectionDispatch.set(false);
        try {
            return this.bus.post(event);
        } catch (Exception e) {
            markCheckedDispatchFailed();
            NekoJS.LOGGER.error("Error during CancellableEventBus execution", e);
            return false;
        } finally {
            restoreDispatchMode(previous);
        }
    }

    /// Posts by key and returns whether the event was cancelled. Logs caught dispatch
    /// exceptions and returns `false`. Throws [IllegalStateException] on a non-dispatch bus.
    @SuppressWarnings("unchecked")
    public boolean post(EVENT event, KEY key) {
        if (canDispatch()) {
            Boolean previous = collectionDispatch.get();
            collectionDispatch.set(false);
            try {
                return ((DispatchEventBus<EVENT, KEY>) bus).post(event, key);
            } catch (Exception e) {
                markCheckedDispatchFailed();
                NekoJS.LOGGER.error("Error during EventBus execution", e);
            } finally {
                restoreDispatchMode(previous);
            }
            return false;
        }
        throw new IllegalStateException("This bus is not dispatchable");
    }

    /** Returns the set of registered keys. Returns an empty set for non-dispatch buses. */
    @SuppressWarnings("unchecked")
    public Set<KEY> registeredKeys() {
        if (canDispatch()) {
            return ((DispatchEventBus<EVENT, KEY>) bus).registeredKeys();
        }
        return Set.of();
    }

    /// Returns `true` when a registration is accepted. Candidate registrations receive
    /// production events only after commit. Registration throws [IllegalArgumentException]
    /// if the listener is missing or not callable.
    ///
    /// - `bus(listener)` uses `NORMAL` priority.
    /// - `bus(priority, listener)` sets the priority on a non-dispatch bus.
    /// - Dispatch buses accept `bus(key, listener)` or `bus(priority, key, listener)`.
    ///   In the two-argument form, even `"HIGH"` is a key.
    ///
    /// Priorities are case-insensitive: `HIGHEST`, `HIGH`, `NORMAL`, `LOW`, `LOWEST`.
    /// Return `true` from the listener to cancel a cancellable event.
    @Override
    public Object execute(Value... args) {
        return executeFiltered(args, null);
    }

    public final Object executeFiltered(Value[] args, @Nullable Predicate<Object> filter) {
        return executeFiltered(args, filter, false);
    }

    @ApiStatus.Internal
    public final Object executeStableModule(Value[] args, @Nullable Predicate<Object> filter) {
        return executeFiltered(args, filter, true);
    }

    private Object executeFiltered(Value[] args, @Nullable Predicate<Object> filter, boolean stableModule) {
        var subscription = EventSubscriptionArguments.parse(args, canDispatch());
        Value listener = subscription.listener();
        ScriptType type = ScriptContextRegistry.scriptTypeOf(listener.getContext());
        String scriptId = ScriptContextRegistry.currentScriptIdOf(listener.getContext());
        PendingListener pending = new PendingListener(this, subscription.priority(), listener, subscription.key(), type, scriptId,
                filter, stableModule);
        if (ScriptManager.collectPendingListener(listener.getContext(), pending)) {
            return true;
        }
        pending.activate();
        return true;
    }

    /// A dispatch priority must be followed by both a key and a listener.
    static int priorityArgOffset(Value[] args, boolean dispatchable) {
        return EventSubscriptionArguments.priorityArgOffset(args, dispatchable);
    }

    /// A listener registration that can be collected before it is attached to the bus.
    /// Prepare candidate keys before activating the batch.
    public static final class PendingListener {
        private final EventBusJS<?, ?> owner;
        private final byte priority;
        private final Value listener;
        private final Value key;
        private final ScriptType type;
        private final String scriptId;
        private final @Nullable Predicate<Object> filter;
        private final boolean stableModule;

        /// Resolved dispatch key, or `null` for an unkeyed listener or before preparation.
        private Object resolvedKey;
        private boolean prepared;
        /** The token is retained so a failed commit can remove a partially activated listener. */
        private EventListenerToken<?> activatedToken;

        PendingListener(EventBusJS<?, ?> owner, byte priority, Value listener, Value key,
                        ScriptType type, String scriptId) {
            this(owner, priority, listener, key, type, scriptId, null, false);
        }

        private PendingListener(EventBusJS<?, ?> owner, byte priority, Value listener, Value key,
                                ScriptType type, String scriptId, @Nullable Predicate<Object> filter,
                                boolean stableModule) {
            this.owner = owner;
            this.priority = priority;
            this.listener = listener;
            this.key = key;
            this.type = type;
            this.scriptId = scriptId;
            this.filter = filter;
            this.stableModule = stableModule;
        }

        private boolean accepts(Object event) {
            return filter == null || filter.test(event);
        }

        /** Associated bus. The candidate collector uses it to pick the pending registrations that belong
         * to this bus. */
        public EventBusJS<?, ?> owner() {
            return owner;
        }

        /** Registration priority (candidate collector sorts stably by priority, following the EventBusBase compilation snapshot order). */
        public byte priority() {
            return priority;
        }

        public boolean matchesCollectionKey(Object dispatchKey) {
            return resolvedKey == null || Objects.equals(resolvedKey, dispatchKey);
        }

        /// Invokes the listener directly on the owner thread with its script ID and callback
        /// scope. Unlike normal dispatch, collection propagates failures to the collector.
        public void executeForCollection(Object event) {
            if (!accepts(event)) return;
            Context context = listener.getContext();
            String previousScriptId = ScriptContextRegistry.switchCurrentScriptId(context, scriptId);
            ScriptManager.noteCallbackEnter();
            try {
                listener.executeVoid(event);
            } finally {
                try { ScriptContextRegistry.restoreCurrentScriptId(context, previousScriptId); }
                finally { ScriptManager.noteCallbackExit(); }
            }
        }

        /** {@link ScriptType} of the registration source (dispatch mirror bucketing key). */
        public ScriptType type() {
            return type;
        }

        /** Registration source script id (used for mirror bookkeeping and script-based cleanup; also the source attribution key for candidate failure results). */
        public String scriptId() {
            return scriptId;
        }

        /** The bus this listener registers on. Pending listeners are filtered per bus when they are collected. */
        public EventBusJS<?, ?> ownerBus() {
            return owner;
        }

        /** The listener guest function. Collection callbacks run it on the owner thread. */
        public Value listenerValue() {
            return listener;
        }

        /// Resolves the dispatch key once without registering the listener. Call before
        /// candidate activation and outside a JS call frame so conversion errors fail the reload.
        public void prepareForActivation() {
            owner.preparePending(this);
        }

        /// Call once to register the listener; repeated calls create duplicates. Prepared
        /// keys need no further conversion. If a later step fails, call [#deactivate()]
        /// to remove the registration.
        public void activate() {
            owner.activatePending(this);
        }

        /** Roll back this listener if commit activated it before a later step failed. */
        public void deactivate() {
            owner.deactivatePending(this);
        }
    }

    /// Activates candidates while retaining the old tokens. An activation failure removes
    /// the candidates already activated by this call. Finish the batch to remove the old
    /// tokens, or roll it back to remove the new ones.
    public PendingCommit preparePendingListeners(ScriptType type, List<PendingListener> pending) {
        return preparePendingListeners(type, pending, context -> true);
    }

    /** Select old activation owners rather than a source name reused by a newer activation. */
    public PendingCommit preparePendingListeners(ScriptType type, List<PendingListener> pending,
            Predicate<Context> replaced) {
        if (type == null) return null;
        List<ScriptEventListenerToken<EVENT>> old = tokensByType.get(type) == null
                ? List.of() : tokensByType.get(type).stream().filter(token -> replaced.test(token.context())).toList();
        List<PendingListener> owned = pending == null ? List.of() : pending.stream()
                .filter(candidate -> candidate != null && candidate.owner() == this
                        && candidate.type() == type)
                .toList();
        List<PendingListener> activated = new ArrayList<>();
        try {
            for (PendingListener candidate : owned) {
                candidate.activate();
                activated.add(candidate);
            }
        } catch (Throwable failure) {
            for (PendingListener candidate : activated) {
                try {
                    candidate.deactivate();
                } catch (Throwable cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error errorFailure) throw errorFailure;
            throw new IllegalStateException("Failed to commit pending listeners", failure);
        }

        return new PendingCommit(this, type, old, activated);
    }

    /** Counts active listeners retained by an owner-selective replacement. */
    protected final long retainedListenerCount(ScriptType type, Predicate<Context> replaced) {
        var tokens = tokensByType.get(type);
        return tokens == null ? 0 : tokens.stream().filter(token -> !replaced.test(token.context())).count();
    }

    /** Complete a previously prepared listener replacement. */
    public void commitPendingListeners(ScriptType type, List<PendingListener> pending) {
        PendingCommit commit = preparePendingListeners(type, pending);
        if (commit != null) {
            commit.finish();
        }
    }

    /** A prepared listener replacement that can be finished or rolled back as part of a bridge batch. */
    public static final class PendingCommit {
        private final EventBusJS<?, ?> owner;
        private final ScriptType type;
        private final List<?> old;
        private final List<PendingListener> activated;

        private PendingCommit(EventBusJS<?, ?> owner, ScriptType type, List<?> old,
                              List<PendingListener> activated) {
            this.owner = owner;
            this.type = type;
            this.old = old;
            this.activated = List.copyOf(activated);
        }

        public void finish() {
            owner.finishPending(this);
        }

        public void rollback() {
            for (PendingListener listener : activated) {
                listener.deactivate();
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void finishPending(PendingCommit commit) {
        List<ScriptEventListenerToken<EVENT>> old = (List<ScriptEventListenerToken<EVENT>>) (List<?>) commit.old;

        // Remove only the tokens captured before activation.
        tokensByType.computeIfPresent(commit.type, (ignored, tokens) -> {
            tokens.removeIf(old::contains);
            return tokens.isEmpty() ? null : tokens;
        });
        for (ScriptEventListenerToken<EVENT> token : old) {
            bus.unregister(token.token());
        }
    }

    /// Resolves the key without changing the bus or token buckets.
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void preparePending(PendingListener pending) {
        if (pending.prepared) return;
        Object resolved = null;
        if (canDispatch() && pending.key != null) {
            var dispatchBus = (DispatchEventBus<EVENT, KEY>) this.bus;
            resolved = pending.key.as(dispatchBus.dispatchKey().keyType());
        }
        pending.resolvedKey = resolved;
        pending.prepared = true;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void activatePending(PendingListener pending) {
        EventBusJS<EVENT, KEY> self = (EventBusJS<EVENT, KEY>) this;
        byte priority = pending.priority;
        Value listener = pending.listener;
        boolean cancellable = canCancel();
        boolean dispatch = canDispatch();
        EventListenerToken<EVENT> token = null;
        try {
            if (dispatch) {
                var dispatchBus = (DispatchEventBus<EVENT, KEY>) this.bus;
                // Only unprepared registrations convert the key here.
                KEY dispatchKey = pending.prepared
                        ? (KEY) pending.resolvedKey
                        : (pending.key == null ? null : pending.key.as(dispatchBus.dispatchKey().keyType()));
                if (cancellable) {
                    token = dispatchKey != null
                            ? self.registerDispatchCancellable(priority, listener, dispatchKey, pending)
                            : self.registerCancellable(priority, listener, pending);
                } else {
                    token = dispatchKey != null
                            ? self.registerDispatch(priority, listener, dispatchKey, pending)
                            : self.register(priority, listener, pending);
                }
            } else if (cancellable) {
                token = self.registerCancellable(priority, listener, pending);
            } else {
                token = self.register(priority, listener, pending);
            }
            EventListenerToken<EVENT> activated = token;
            // Publish the token atomically with respect to bucket cleanup.
            this.tokensByType.compute(pending.type, (ignored, tokens) -> {
                List<ScriptEventListenerToken<EVENT>> list =
                        tokens == null ? new CopyOnWriteArrayList<>() : tokens;
                list.add(new ScriptEventListenerToken<>(activated, pending.scriptId, pending.listener.getContext(),
                        pending.stableModule));
                return list;
            });
            pending.activatedToken = token;
        } catch (Throwable failure) {
            if (token != null) {
                try {
                    self.bus.unregister(token);
                } catch (Throwable cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error errorFailure) throw errorFailure;
            throw new IllegalStateException("Failed to activate pending listener", failure);
        }
    }

    @SuppressWarnings("unchecked")
    private void deactivatePending(PendingListener pending) {
        EventListenerToken<?> token = pending.activatedToken;
        if (token == null) return;
        try {
            bus.unregister((EventListenerToken<EVENT>) token);
        } finally {
            tokensByType.computeIfPresent(pending.type, (ignored, tokens) -> {
                tokens.removeIf(entry -> entry.token() == token);
                return tokens.isEmpty() ? null : tokens;
            });
            pending.activatedToken = null;
        }
    }

    private boolean skipDeadContext(Context context) {
        if (ScriptManager.isCandidateContext(context) && !Boolean.TRUE.equals(collectionDispatch.get())) return true;
        if (!ScriptManager.isContextDead(context)) return false;
        markCheckedDispatchFailed();
        if (Boolean.TRUE.equals(collectionDispatch.get())) throw new IllegalStateException();
        return true;
    }

    private void propagateCollectionFailure(Throwable failure) {
        Throwable hostFailure = failure;
        if (failure instanceof PolyglotException polyglotFailure
                && polyglotFailure.isHostException()) {
            hostFailure = polyglotFailure.asHostException();
        }
        if (hostFailure instanceof InterruptedException) Thread.currentThread().interrupt();
        if (hostFailure instanceof Error errorFailure) throw errorFailure;
        if (!Boolean.TRUE.equals(collectionDispatch.get())) return;
        if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
        throw new RuntimeException(failure);
    }

    private EventListenerToken<EVENT> register(byte priority, Value listener, PendingListener pending) {
        Context context = listener.getContext();
        ScriptType type = ScriptContextRegistry.scriptTypeOf(context);
        String scriptId = ScriptContextRegistry.currentScriptIdOf(context);
        return this.bus.listen(priority, event -> {
            if (skipDeadContext(context)) {
                return;
            }
            try {
                if (!pending.accepts(event)) return;
                String previousScriptId = ScriptContextRegistry.switchCurrentScriptId(context, scriptId);
                ScriptManager.noteCallbackEnter();
                try {
                    listener.executeVoid(event);
                } finally {
                    try { ScriptContextRegistry.restoreCurrentScriptId(context, previousScriptId); }
                    finally { ScriptManager.noteCallbackExit(); }
                }
            } catch (Throwable e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                if (e instanceof Error) throw (Error) e;
                // A callback can terminate its Context after the entry script has returned.
                ScriptManager.reportContextKilled(context, e);
                propagateCollectionFailure(e);
                recordListenerError(context, type, scriptId, "normal", null, event, e);
            }
        });
    }

    private EventListenerToken<EVENT> registerCancellable(byte priority, Value listener, PendingListener pending) {
        Context context = listener.getContext();
        ScriptType type = ScriptContextRegistry.scriptTypeOf(context);
        String scriptId = ScriptContextRegistry.currentScriptIdOf(context);
        var bus = (CancellableEventBus<EVENT>) this.bus;

        return bus.listen(priority, event -> {
            if (skipDeadContext(context)) {
                return false;
            }
            try {
                if (!pending.accepts(event)) return false;
                String previousScriptId = ScriptContextRegistry.switchCurrentScriptId(context, scriptId);
                ScriptManager.noteCallbackEnter();
                try {
                    Value result = listener.execute(event);
                    return result.isBoolean() && result.asBoolean();
                } finally {
                    try { ScriptContextRegistry.restoreCurrentScriptId(context, previousScriptId); }
                    finally { ScriptManager.noteCallbackExit(); }
                }
            } catch (Throwable e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                if (e instanceof Error) throw (Error) e;
                ScriptManager.reportContextKilled(context, e);
                propagateCollectionFailure(e);
                recordListenerError(context, type, scriptId, "cancellable", null, event, e);
            }
            return false; // Default: do not cancel event on error
        });
    }

    private <K> EventListenerToken<EVENT> registerDispatch(byte priority, Value listener, K key, PendingListener pending) {
        Context context = listener.getContext();
        ScriptType type = ScriptContextRegistry.scriptTypeOf(context);
        String scriptId = ScriptContextRegistry.currentScriptIdOf(context);
        var bus = (DispatchEventBus<EVENT, K>) this.bus;

        return bus.listen(
                key,
                priority,
                event -> {
                    if (skipDeadContext(context)) {
                        return;
                    }
                    try {
                        if (!pending.accepts(event)) return;
                        String previousScriptId = ScriptContextRegistry.switchCurrentScriptId(context, scriptId);
                        ScriptManager.noteCallbackEnter();
                        try {
                            if (listener.canExecute()) {
                                listener.executeVoid(event);
                            }
                        } finally {
                            try { ScriptContextRegistry.restoreCurrentScriptId(context, previousScriptId); }
                            finally { ScriptManager.noteCallbackExit(); }
                        }
                    } catch (Throwable e) {
                        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                        if (e instanceof Error) throw (Error) e;
                        ScriptManager.reportContextKilled(context, e);
                        propagateCollectionFailure(e);
                        recordListenerError(context, type, scriptId, "dispatch", key, event, e);
                    }
                }
        );
    }

    private <K> EventListenerToken<EVENT> registerDispatchCancellable(byte priority, Value listener, K key, PendingListener pending) {
        Context context = listener.getContext();
        ScriptType type = ScriptContextRegistry.scriptTypeOf(context);
        String scriptId = ScriptContextRegistry.currentScriptIdOf(context);
        var bus = (DispatchCancellableEventBus<EVENT, K>) this.bus;

        return bus.listen(
                key,
                priority,
                event -> {
                    if (skipDeadContext(context)) {
                        return false;
                    }
                    try {
                        if (!pending.accepts(event)) return false;
                        String previousScriptId = ScriptContextRegistry.switchCurrentScriptId(context, scriptId);
                        ScriptManager.noteCallbackEnter();
                        try {
                            if (listener.canExecute()) {
                                Value result = listener.execute(event);
                                return result.isBoolean() && result.asBoolean();
                            }
                        } finally {
                            try { ScriptContextRegistry.restoreCurrentScriptId(context, previousScriptId); }
                            finally { ScriptManager.noteCallbackExit(); }
                        }
                    } catch (Throwable e) {
                        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                        if (e instanceof Error) throw (Error) e;
                        ScriptManager.reportContextKilled(context, e);
                        propagateCollectionFailure(e);
                        recordListenerError(context, type, scriptId, "dispatchCancellable", key, event, e);
                    }
                    return false; // Default: do not cancel event on error
                }
        );
    }

    private void recordListenerError(Context context, ScriptType type, String scriptId, String mode,
                                     Object dispatchKey, EVENT event, Throwable throwable) {
        markCheckedDispatchFailed();
        String eventClass = event == null ? "null" : event.getClass().getName();
        String keyText = dispatchKey == null ? "" : " key=" + dispatchKey;
        String kind = "event mode=" + mode
                + " bus=" + bus.eventType().getName()
                + " event=" + eventClass
                + " script=" + (scriptId == null || scriptId.isBlank() ? "unknown" : scriptId)
                + " thread=" + Thread.currentThread().getName()
                + keyText;
        ScriptErrorReporter.recordCallbackError(context, type, kind, throwable);
    }

    private record ScriptEventListenerToken<EVENT>(EventListenerToken<EVENT> token, String scriptId, Context context,
                                                   boolean stableModule) {}
}
