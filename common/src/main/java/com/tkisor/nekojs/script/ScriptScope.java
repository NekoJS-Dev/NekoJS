package com.tkisor.nekojs.script;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/// Lifetime of a single entry in one Context. Capture it at registration time, since a later
/// evaluation of the same script id gets a fresh scope. A null id owns Context-level resources.
public final class ScriptScope {
    private final Group group;
    private final Map<Registration, Runnable> cleanups = new LinkedHashMap<>();
    private volatile boolean active;

    private ScriptScope(Group group) {
        this.group = group;
        this.active = !group.closed;
    }

    public boolean isActive() {
        return active;
    }

    /// Retain one resource until cancellation or teardown. Late registrations clean up immediately.
    public Registration onClose(Runnable cleanup) {
        Objects.requireNonNull(cleanup);
        synchronized (group) {
            if (active) {
                var registration = new Registration(this);
                cleanups.put(registration, cleanup);
                return registration;
            }
        }
        cleanup.run();
        return new Registration(null);
    }

    /// Detaching releases the cleanup and its captures without affecting sibling resources.
    public static final class Registration {
        private volatile ScriptScope scope;

        private Registration(ScriptScope scope) {
            this.scope = scope;
        }

        public void detach() {
            ScriptScope current = scope;
            if (current == null) return;
            synchronized (current.group) {
                current.cleanups.remove(this);
                scope = null;
            }
        }
    }

    int resourceCount() {
        synchronized (group) {
            return cleanups.size();
        }
    }

    /// The runtime environment owns this group. The global Context index only stores weak references.
    static final class Group implements AutoCloseable {
        private final Map<String, ScriptScope> entries = new LinkedHashMap<>();
        private boolean closed;

        synchronized ScriptScope scope(String id) {
            if (closed) return new ScriptScope(this);
            return entries.computeIfAbsent(id, ignored -> new ScriptScope(this));
        }

        void closeEntry(String id) {
            List<Runnable> actions = new ArrayList<>();
            synchronized (this) {
                ScriptScope scope = entries.remove(id);
                if (scope == null) return;
                scope.invalidate(actions);
            }
            release(actions);
        }

        void closeMatching(Predicate<String> matches) {
            List<Runnable> actions = new ArrayList<>();
            synchronized (this) {
                entries.entrySet().removeIf(entry -> {
                    if (!matches.test(entry.getKey())) return false;
                    entry.getValue().invalidate(actions);
                    return true;
                });
            }
            release(actions);
        }

        @Override
        public void close() {
            List<Runnable> actions = new ArrayList<>();
            synchronized (this) {
                if (closed) return;
                closed = true;
                entries.values().forEach(scope -> scope.invalidate(actions));
                entries.clear();
            }
            release(actions);
        }
    }

    // Invalidate the entire selection under the group lock before any cleanup can re-enter.
    private void invalidate(List<Runnable> actions) {
        active = false;
        cleanups.forEach((registration, action) -> {
            registration.scope = null;
            actions.add(action);
        });
        cleanups.clear();
    }

    private static void release(List<Runnable> actions) {
        Throwable first = null;
        for (int i = actions.size() - 1; i >= 0; i--) {
            try {
                actions.get(i).run();
            } catch (Throwable failure) {
                if (first == null) first = failure;
                else if (first != failure) first.addSuppressed(failure);
            }
        }
        if (first instanceof Error error) throw error;
        if (first instanceof RuntimeException failure) throw failure;
        if (first != null) throw new IllegalStateException("[NEKO-1017] Script resource cleanup failed", first);
    }
}
