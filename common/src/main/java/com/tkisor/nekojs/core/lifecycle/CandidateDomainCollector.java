package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import graal.graalvm.polyglot.Context;
import java.util.List;

/// [NekoRuntimeRoot] owns the collectors. During `DOMAIN_PLAN`, between `EVENT_PLAN` and
/// `STATE_PLAN`, [#collect(Handle)] runs once per candidate on the reload owner thread
/// under the instance lock. An uncaught exception rejects the candidate and leaves the
/// active generation in place.
///
/// Use [Handle#dispatch] to propagate listener errors, or [Handle#listenersOf] and
/// [Handle#execute] to record individual failures for preflight. Submit the inert plan
/// through [Handle#registerPlan(CandidateStatePlan)] for joint preflight and publication.
/// Register an empty plan when no listeners remain so commit can restore the baseline.
public interface CandidateDomainCollector {

    /**
     * Collector id, used to tell domains apart in failure results (for example
     * {@code "item-block-modification"}).
     */
    String domain();

    /**
     * The ScriptType this collector takes part in; the collector is only called during a
     * reload of that type (for example SERVER).
     */
    ScriptType scriptType();

    /**
     * Collects a candidate: dispatches the collect events to the candidate's pending listeners and
     * registers the domain plan. A throw fails the candidate.
     */
    void collect(Handle handle);

    /**
     * Rebuilds whole-type contributions after an activation is removed. The handle exposes
     * surviving active listeners without re-running entry scripts. Contexts may be empty;
     * plans join a detached preflight/publication batch. Owners whose generation resources
     * already remove their own contributions can override this with a no-op.
     */
    default void reconcileAfterRemoval(Handle handle) { collect(handle); }

    /**
     * Handle for one collect call: the candidate Context, the dispatch primitives that
     * target the candidate's pending listeners, and plan registration. It is valid only for the
     * duration of the enclosing {@link #collect(Handle)} call.
     */
    interface Handle {

        /**
         * The Context of the candidate being built, used to decide where a joint plan is
         * registered from.
         */
        Context candidateContext();

        /** All participants in a joint replacement, in deterministic initialization order. */
        default List<Context> candidateContexts() {
            return List.of(candidateContext());
        }

        ScriptType scriptType();

        /// Returns pending listeners in descending priority, then registration order.
        /// They remain off the live bus until commit. Use {@link #execute} to handle each
        /// listener's errors separately.
        ///
        /// @throws UnsupportedOperationException for keyed buses, since collection has no dispatch key
        List<EventBusJS.PendingListener> listenersOf(EventBusJS<?, ?> bus);

        /**
         * Runs one candidate listener in the candidate Context on the same owner thread.
         * It applies the same scriptId switch and callback depth marker as production dispatch.
         * Exceptions <b>propagate up</b>; the collector decides whether to catch them.
         */
        void execute(EventBusJS.PendingListener listener, Object event);

        /**
         * Convenience collect dispatch: sends the event in dispatch order to every pending
         * listener this candidate collected on the bus. An exception thrown by a listener callback
         * propagates up (it fails the candidate, or the caller handles it).
         */
        default void dispatch(EventBusJS<?, ?> bus, Object event) {
            for (EventBusJS.PendingListener listener : listenersOf(bus)) {
                execute(listener, event);
            }
        }

        /**
         * Attaches a domain plan to the candidate's joint batch. Same as
         * {@code ScriptManager.registerCandidatePlan}.
         */
        void registerPlan(CandidateStatePlan plan);
    }
}
