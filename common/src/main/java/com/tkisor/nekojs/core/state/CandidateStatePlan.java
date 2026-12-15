package com.tkisor.nekojs.core.state;

/// A candidate runs every [#preflight()] before any plan can [#publish()].
/// Plans publish before the frozen `global` and `shared` write sets. If preflight
/// fails, [#discard()] releases the candidate's resources without publishing any plan.
public interface CandidateStatePlan {

    /** Plan identifier. It becomes the domain of a failure result, for example {@code "test-plan"} or
     * {@code "item-modification"}. */
    String domain();

    /// Checks compatibility with committed state without visible side effects.
    /// In `STATE_PLAN`, a [GlobalStateException] retains its domain. Other failures
    /// reject the candidate as `state-plan-preflight:<domain>` using [#domain()].
    void preflight();

    /// Publishes at commit. Must not throw or modify the frozen state views.
    /// A failure stops the generation switch and leaves the write sets unpublished,
    /// but does not roll back side effects of this or earlier plans.
    void publish();

    default void afterCommit() {
    }

    /// Releases candidate resources on the owner thread after failure or cancellation.
    /// Must be idempotent, must not throw, and must do nothing after [#publish()] because
    /// generation close also calls this method. Cleanup continues if a discard fails.
    default void discard() {
    }
}
