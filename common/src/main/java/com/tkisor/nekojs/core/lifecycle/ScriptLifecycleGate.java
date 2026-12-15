package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.NekoJS;
import java.util.ArrayList;
import java.util.List;

/// Guards lifecycle entry for one script type. The caller holds its instance lock
/// from [#tryEnter] through [#exit] to serialize operations across threads.
/// Managed callbacks cannot start a top-level load or reload. The only nesting is
/// one `LOAD` inside `RELOAD` for the startup reset.
///
/// Call [#requestClose()] before taking the lock to block pending loads and reloads.
/// Close cannot nest: if rejected, retry teardown once the current operation exits.
/// [#markClosed()] permanently blocks further loads and reloads.
public final class ScriptLifecycleGate {

    /** Kinds of lifecycle operation. */
    public enum Operation {
        RELOAD,
        LOAD,
        CLOSE
    }

    /** Result of entering, as the caller observes it, not internal lock state. */
    public enum Decision {
        /** Entered; the caller continues and calls {@link #exit(Operation)} in a finally block. */
        EXECUTED,
        /** Re-entry on the same thread, or a request from inside a managed callback. Never recurse; report the rejection. */
        REJECTED_REENTRANT,
        /** Close was requested but is not finished: unstarted work is rejected, work in flight is preempted by close. */
        REJECTED_CLOSING,
        /// The caller has finished closing; loads and reloads are no longer allowed.
        REJECTED_CLOSED
    }

    private Thread owner;
    private int depth;
    private Operation outer;
    private volatile boolean closeRequested;
    private volatile boolean closed;
    private volatile boolean activeFailed;

    private static final ThreadLocal<Integer> CALLBACK_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<List<Runnable>> CALLBACK_RELEASES = new ThreadLocal<>();
    private static final ThreadLocal<CallbackToken> CALLBACK_TOKEN = new ThreadLocal<>();

    private record CallbackToken(int depth, CallbackToken parent) {}

    public static boolean isInCallback() {
        return CALLBACK_DEPTH.get() > 0;
    }

    /** Returns a thread-bound identity for the current callback, or null outside a callback. */
    public static Object callbackToken() {
        int depth = CALLBACK_DEPTH.get();
        if (depth == 0) return null;
        CallbackToken token = CALLBACK_TOKEN.get();
        if (token == null || token.depth() != depth) {
            token = new CallbackToken(depth, token);
            CALLBACK_TOKEN.set(token);
        }
        return token;
    }

    /** Defer owner teardown until every nested guest callback has returned. */
    public static void afterCallback(Runnable release) {
        if (!isInCallback()) throw new IllegalStateException("[NEKO-1017] No callback owns deferred teardown");
        var releases = CALLBACK_RELEASES.get();
        if (releases == null) {
            releases = new ArrayList<>();
            CALLBACK_RELEASES.set(releases);
        }
        releases.add(release);
    }

    /**
     * Enters a managed callback (the body of an event listener or timer callback). The caller
     * (EventBusJS / NekoNodeTimers) pairs it with exitCallback() around the guest callback. It
     * only updates a thread-local counter: no lock, and no access to the Context.
     */
    public static void enterCallback() {
        CALLBACK_DEPTH.set(CALLBACK_DEPTH.get() + 1);
    }

    /** Leaves a managed callback; pairs with {@link #enterCallback()}. */
    public static void exitCallback() {
        int depth = CALLBACK_DEPTH.get();
        CallbackToken token = CALLBACK_TOKEN.get();
        if (token != null && token.depth() == depth) {
            if (token.parent() == null) CALLBACK_TOKEN.remove();
            else CALLBACK_TOKEN.set(token.parent());
        }
        int remaining = depth - 1;
        if (remaining <= 0) {
            CALLBACK_DEPTH.remove();
            var releases = CALLBACK_RELEASES.get();
            CALLBACK_RELEASES.remove();
            if (releases != null) {
                for (Runnable release : releases) {
                    try { release.run(); }
                    catch (Throwable failure) {
                        NekoJS.LOGGER.error("[NEKO-1017] Deferred callback teardown failed", failure);
                    }
                }
            }
        } else {
            CALLBACK_DEPTH.set(remaining);
        }
    }

    /**
     * Requests entry into a lifecycle. The caller must already hold the instance lock.
     *
     * @return the decision; when it is not {@link Decision#EXECUTED} no gate state changed, the caller
     *         must not run the lifecycle body and must report the rejection to the outside
     */
    public Decision tryEnter(Operation op) {
        if (op == Operation.CLOSE) {
            // Defer teardown until the active operation has unwound.
            if (depth > 0) {
                return Decision.REJECTED_REENTRANT;
            }
            owner = Thread.currentThread();
            outer = op;
            depth = 1;
            return Decision.EXECUTED;
        }
        if (closed) {
            return Decision.REJECTED_CLOSED;
        }
        if (closeRequested) {
            return Decision.REJECTED_CLOSING;
        }
        if (depth > 0) {
            if (op == Operation.LOAD && outer == Operation.RELOAD && depth == 1) {
                depth++;
                return Decision.EXECUTED;
            }
            return Decision.REJECTED_REENTRANT;
        }
        if (CALLBACK_DEPTH.get() > 0) {
            return Decision.REJECTED_REENTRANT;
        }
        owner = Thread.currentThread();
        outer = op;
        depth = 1;
        return Decision.EXECUTED;
    }

    /// While holding the instance lock, call once in `finally` for each
    /// [Decision#EXECUTED] returned by [#tryEnter(Operation)].
    public void exit(Operation op) {
        if (depth <= 0) {
            throw new IllegalStateException("ScriptLifecycleGate.exit without matching tryEnter(" + op + ")");
        }
        depth--;
        if (depth == 0) {
            owner = null;
            outer = null;
        }
    }

    /** Whether a lifecycle is in progress. Reads gate state, so call it while holding the lock. */
    public boolean isInLifecycle() {
        return depth > 0;
    }

    /**
     * Requests close. The close side sets this <i>before</i> it takes the instance lock, so any other
     * thread that gets the lock afterwards sees the rejection: close wins over a reload that has not
     * started.
     */
    public void requestClose() {
        closeRequested = true;
    }

    public boolean isCloseRequested() {
        return closeRequested;
    }

    /// Marks teardown complete. Callers check [#isClosed] before entering `CLOSE` again.
    public void markClosed() {
        closed = true;
    }

    public boolean isClosed() {
        return closed;
    }

    /** Stops dispatch to a terminated active generation until explicit recovery or close. */
    public void markActiveFailed() {
        activeFailed = true;
    }

    public void clearActiveFailed() {
        activeFailed = false;
    }

    public boolean isActiveFailed() {
        return activeFailed;
    }
}
