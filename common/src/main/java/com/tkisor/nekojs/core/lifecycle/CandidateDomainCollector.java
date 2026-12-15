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

    /// Collects declarations from the proposed participants and registers a domain plan.
    /// An exception rejects the replacement.
    void collect(Handle handle);

    /**
     * Rebuilds whole-type contributions after an activation is removed. The handle exposes
     * surviving active listeners without re-running entry scripts. Contexts may be empty;
     * plans join a detached preflight/publication batch. Owners whose generation resources
     * already remove their own contributions can override this with a no-op.
     */
    default void reconcileAfterRemoval(Handle handle) { collect(handle); }

    /// Declaration dispatch and plan registration are valid only during the enclosing
    /// [#collect(Handle)] or [#reconcileAfterRemoval(Handle)] call.
    interface Handle {

        /// The first new context, or `null` during a removal without a replacement.
        Context candidateContext();

        /// Newly prepared contexts in initialization order. A removal can have none.
        default List<Context> candidateContexts() {
            Context candidate = candidateContext();
            return candidate == null ? List.of() : List.of(candidate);
        }

        /// Every context contributing to the new tables, including surviving activations.
        /// Use this for declarations made during script initialization, such as renderers.
        default List<Context> participantContexts() {
            return candidateContexts();
        }

        ScriptType scriptType();

        /// Returns candidate and retained declaration listeners in descending priority,
        /// then participant and registration order. Only new listeners join the bus at commit.
        /// Use [#execute] to handle each listener's errors separately.
        ///
        /// @throws UnsupportedOperationException for keyed buses, since collection has no dispatch key
        List<EventBusJS.PendingListener> listenersOf(EventBusJS<?, ?> bus);

        /// Invokes one declaration on the owner thread with its original script ID and
        /// callback scope. Exceptions propagate to the collector.
        void execute(EventBusJS.PendingListener listener, Object event);

        /// Dispatches to all participating declarations in priority order.
        default void dispatch(EventBusJS<?, ?> bus, Object event) {
            for (EventBusJS.PendingListener listener : listenersOf(bus)) {
                execute(listener, event);
            }
        }

        /// Attaches the plan to the joint batch, including removal-only batches.
        void registerPlan(CandidateStatePlan plan);
    }
}
