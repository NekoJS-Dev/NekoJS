package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.core.error.ErrorTracker;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.script.ScriptOwner;
import com.tkisor.nekojs.script.ScriptScope;
import graal.graalvm.polyglot.Value;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/// Node-compatible timer backend for setTimeout, setInterval and setImmediate.
/// A worker queues callbacks for the owning tick. STARTUP has no tick, so its
/// zero-delay callbacks enter the queue directly and run during startup drains.
/// Reload cancels all timers registered by the old script.
public final class NekoNodeTimers implements AutoCloseable {
    /**
     * Size limit of the ready queue. While the game thread is blocked, a 1ms interval piles up without
     * bound; past the limit a new callback is dropped and recorded.
     */
    private static final int MAX_READY_QUEUE_SIZE = 4096;
    /**
     * Maximum callbacks run in one flush, so one tick cannot keep processing callbacks and freeze the tick.
     */
    private static final int MAX_CALLBACKS_PER_FLUSH = 256;
    /// Registration slots are released on cancellation or when a one-shot callback is dequeued.
    private static final int MAX_SCHEDULED_TIMERS = 1024;

    private final ScriptType scriptType;
    private final ErrorTracker errorTracker;
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "NekoJS-NodeTimers");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicInteger ids = new AtomicInteger(1);
    private final Map<Integer, ScheduledTimer> tasks = new ConcurrentHashMap<>();
    private final Queue<TimerCallback> ready = new ConcurrentLinkedQueue<>();
    private volatile boolean closed;

    public NekoNodeTimers(ScriptType scriptType, ErrorTracker errorTracker) {
        this.scriptType = scriptType;
        this.errorTracker = errorTracker;
        scheduler.setRemoveOnCancelPolicy(true);
    }

    public synchronized int setTimeout(Value callback, long delayMillis, Object... args) {
        rejectClosed();
        rejectStartupTimer(delayMillis);
        rejectTimerOverflow();
        return schedule(callback, args, Math.max(0L, delayMillis), false);
    }

    public void clearTimeout(int id) {
        cancel(id);
    }

    public synchronized int setInterval(Value callback, long delayMillis, Object... args) {
        rejectClosed();
        if (scriptType == ScriptType.STARTUP) {
            throw new IllegalStateException("setInterval is not supported in startup scripts. Use server_scripts or client_scripts for lifecycle timers.");
        }
        rejectTimerOverflow();
        return schedule(callback, args, Math.max(1L, delayMillis), true);
    }

    private int schedule(Value callback, Object[] args, long delay, boolean repeating) {
        int id = ids.getAndIncrement();
        ScriptOwner owner = ScriptOwner.capture(scriptType, callback == null ? null : callback.getContext());
        TimerCallback timer = new TimerCallback(id, repeating, owner, callback, args);
        // The registration monitor also guards enqueueReady, including zero-delay timers.
        Runnable enqueue = () -> enqueueReady(timer);
        var cleanup = owner.scope().onClose(() -> cancel(id));
        try {
            if (!owner.isActive()) throw new IllegalStateException("[NEKO-1017] Timer registration rejected after scope close");
            if (scriptType == ScriptType.STARTUP) {
                tasks.put(id, new ScheduledTimer(owner, null, cleanup));
                enqueueReady(timer);
            } else {
                ScheduledFuture<?> future = repeating
                        ? scheduler.scheduleAtFixedRate(enqueue, delay, delay, TimeUnit.MILLISECONDS)
                        : scheduler.schedule(enqueue, delay, TimeUnit.MILLISECONDS);
                tasks.put(id, new ScheduledTimer(owner, future, cleanup));
            }
        } catch (RuntimeException | Error failure) {
            cleanup.detach();
            throw failure;
        }
        return id;
    }

    public void clearInterval(int id) {
        cancel(id);
    }

    public int setImmediate(Value callback, Object... args) {
        return setTimeout(callback, 0L, args);
    }

    public void clearImmediate(int id) {
        cancel(id);
    }

    private void rejectStartupTimer(long delayMillis) {
        if (scriptType == ScriptType.STARTUP && delayMillis > 0L) {
            throw new IllegalStateException("Delayed timers are not supported in startup scripts. Use server_scripts or client_scripts for lifecycle timers.");
        }
    }

    /// Throws [IllegalStateException] at the limit, before allocating an ID or scheduling a task.
    private void rejectTimerOverflow() {
        if (tasks.size() >= MAX_SCHEDULED_TIMERS) {
            throw new IllegalStateException("Too many scheduled timers (limit " + MAX_SCHEDULED_TIMERS
                    + "); clearTimeout/clearInterval old timers before registering new ones");
        }
    }

    private synchronized void cancelAll() {
        tasks.values().forEach(ScheduledTimer::cancel);
        tasks.clear();
        ready.clear();
    }

    public synchronized void cancelScript(String scriptId) {
        if (scriptId == null || scriptId.isBlank()) return;
        cancelMatching(scriptId::equals);
    }

    /**
     * Cancels every timer whose script id starts with the given scriptIdPrefix, used when a whole script
     * pack is unloaded. Scripts inside a pack carry the {@code packs/<id>/} or
     * {@code worldpacks/<id>/} prefix; see ScriptPack#idPathPrefix.
     */
    public synchronized void cancelScriptByPrefix(String scriptIdPrefix) {
        if (scriptIdPrefix == null || scriptIdPrefix.isBlank()) return;
        cancelMatching(id -> id.startsWith(scriptIdPrefix));
    }

    private void cancelMatching(Predicate<String> matches) {
        tasks.entrySet().removeIf(entry -> {
            ScheduledTimer timer = entry.getValue();
            String scriptId = timer.owner.scriptId();
            if (scriptId == null || !matches.test(scriptId)) return false;
            timer.cancel();
            return true;
        });
        ready.removeIf(timer -> !tasks.containsKey(timer.id));
    }

    public void flushReadyCallbacks() {
        TimerCallback callback;
        int executed = 0;
        int limit = scriptType == ScriptType.STARTUP ? MAX_SCHEDULED_TIMERS : MAX_CALLBACKS_PER_FLUSH;
        while (!closed && executed < limit && (callback = ready.poll()) != null) {
            // A one-shot frees its slot before invocation. Its queued callback still owns the entry id.
            ScheduledTimer timer = callback.repeating ? tasks.get(callback.id) : tasks.remove(callback.id);
            if (timer == null) continue;
            if (!callback.repeating) timer.cleanup.detach();
            execute(callback);
            executed++;
        }
    }

    /**
     * Enqueues with a bound: when the queue is full a new callback is dropped and one error is recorded
     * (ErrorTracker deduplicates by signature, so this does not flood the log).
     */
    private synchronized void enqueueReady(TimerCallback callback) {
        if (closed || !tasks.containsKey(callback.id)) return;
        if (readyCallbackCount() >= MAX_READY_QUEUE_SIZE) {
            if (!callback.repeating) {
                ScheduledTimer dropped = tasks.remove(callback.id);
                if (dropped != null) dropped.cleanup.detach();
            }
            errorTracker.recordCallbackError(callback.owner.context(), scriptType, callback.errorKind(),
                    new IllegalStateException("Timer queue overflow (" + MAX_READY_QUEUE_SIZE
                            + " callbacks pending); dropping new callback id=" + callback.id));
            return;
        }
        ready.add(callback);
    }

    int readyCallbackCount() {
        return ready.size();
    }

    public boolean hasPendingCallbacks() {
        return !closed && (!ready.isEmpty() || !tasks.isEmpty());
    }

    @Override
    @HideFromJS
    public void close() {
        synchronized (this) {
            closed = true;
            cancelAll();
            scheduler.shutdownNow();
        }
        // The worker only queues callbacks; never wait while holding its enqueue monitor.
        try {
            if (!scheduler.awaitTermination(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("[NEKO-1017] Timer scheduler did not terminate within 2 seconds");
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("[NEKO-1017] Timer scheduler teardown was interrupted", failure);
        }
    }

    private void rejectClosed() {
        if (closed) throw new IllegalStateException("[NEKO-1017] Timer registration rejected after runtime close");
    }

    private synchronized void cancel(int id) {
        ScheduledTimer timer = tasks.remove(id);
        if (timer != null) timer.cancel();
        ready.removeIf(callback -> callback.id == id);
    }

    private void execute(TimerCallback timer) {
        ScriptOwner owner = timer.owner;
        if (closed || timer.callback == null || !owner.isActive() || ScriptManager.isContextDead(owner.context())) return;
        try {
            if (timer.callback.canExecute()) {
                owner.invoke(timer.callback, false, timer.args == null ? new Object[0] : timer.args);
            }
        } catch (Throwable failure) {
            ScriptManager.reportContextKilled(owner.context(), failure);
            errorTracker.recordCallbackError(owner.context(), owner.type(), timer.errorKind(), failure);
        }
    }

    private record ScheduledTimer(ScriptOwner owner, ScheduledFuture<?> future, ScriptScope.Registration cleanup) {
        void cancel() {
            cleanup.detach();
            if (future != null) future.cancel(false);
        }
    }

    private record TimerCallback(int id, boolean repeating, ScriptOwner owner, Value callback, Object[] args) {
        String errorKind() {
            return owner.scriptId() == null ? "timer" : "timer script=" + owner.scriptId();
        }
    }
}
