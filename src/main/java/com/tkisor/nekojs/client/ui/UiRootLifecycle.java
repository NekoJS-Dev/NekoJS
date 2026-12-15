package com.tkisor.nekojs.client.ui;

import com.tkisor.nekojs.core.state.GenerationGlobals;

/// Tracks a JSX root for [JsxHostAdapter]: `CANDIDATE → ACTIVE → CLOSING → CLOSED`.
/// Roots can start active, and discarded candidates can close without becoming active.
/// Failed candidates may reuse a generation number, so a valid root also needs
/// its own [GenerationGlobals] to remain open.
final class UiRootLifecycle {
    enum State { CANDIDATE, ACTIVE, CLOSING, CLOSED }

    private final long generation;
    private final GenerationGlobals globals;
    private State state;

    UiRootLifecycle(boolean createdInCandidate, long generation, GenerationGlobals globals) {
        this.state = createdInCandidate ? State.CANDIDATE : State.ACTIVE;
        this.generation = generation;
        this.globals = globals;
    }

    long generation() {
        return generation;
    }

    State state() {
        return state;
    }

    boolean isClosed() {
        return state == State.CLOSED;
    }

    /**
     * Whether operations of the owning generation may still run: the root is not closing or
     * closed, its globals are alive, and its generation is either the committed one or the
     * single in-flight candidate ({@code activeGeneration + 1}).
     */
    boolean isUsable(long activeGeneration) {
        if (state != State.CANDIDATE && state != State.ACTIVE) return false;
        if (globals.isClosed()) return false;
        return generation == activeGeneration || generation == activeGeneration + 1;
    }

    /// Only an active root of the committed generation may display a screen or receive input.
    boolean isProduction(long activeGeneration) {
        return state == State.ACTIVE && !globals.isClosed() && generation == activeGeneration;
    }

    /// Promotes a live candidate when its generation commits. A mismatch leaves it pending.
    /// Closing and closed roots cannot observe commits.
    void observeCommit(long activeGeneration) {
        if (state == State.CLOSED || state == State.CLOSING) {
            throw new IllegalStateException("[NEKO-7002] UI root cannot observe a commit while "
                    + state + "; generation " + generation);
        }
        if (state == State.CANDIDATE && generation == activeGeneration && !globals.isClosed()) {
            state = State.ACTIVE;
        }
    }

    /**
     * Enters {@code CLOSING} (idempotent: a second close request on {@code CLOSING} or
     * {@code CLOSED} returns without effect so every cleanup path can run unconditionally).
     *
     * @return the state before this call, so callers skip work they already did
     */
    State beginClose() {
        State previous = state;
        if (state == State.CANDIDATE || state == State.ACTIVE) state = State.CLOSING;
        return previous;
    }

    /** Finishes the close started by {@link #beginClose()}; idempotent on {@code CLOSED}. */
    void finishClose() {
        if (state == State.CLOSING) state = State.CLOSED;
        else if (state != State.CLOSED) {
            throw new IllegalStateException("[NEKO-7002] UI root cannot finish a close from "
                    + state + "; generation " + generation);
        }
    }
}
