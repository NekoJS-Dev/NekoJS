package com.tkisor.nekojs.core.state;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Committed state for one namespace managed by [GlobalStateStores]. Per-type and shared
/// stores survive reloads, server stops and world switches until root close. Pack-scoped
/// stores can be released earlier. Closing a generation evicts only its guest values
/// (see [#evictGuestOwned]).
///
/// Candidates stage writes in [MapWriteSet]. All stores in the root use the same lock so
/// private and shared changes can be validated and published atomically.
public final class GlobalStore {

    /**
     * A committed entry: the value, the generation that wrote it (null for a direct Java-side
     * write) and whether it is a guest value.
     */
    static final class Entry {
        final Object value;
        final GenerationGlobals owner;
        final boolean guest;

        Entry(Object value, GenerationGlobals owner, boolean guest) {
            this.value = value;
            this.owner = owner;
            this.guest = guest;
        }
    }

    /// Stages a candidate's changes. [#effectiveGet] checks pending writes before committed data.
    /// The first set or delete captures the key version. A clear discards earlier writes and
    /// captures the store epoch, so any later commit to that store conflicts with the clear.
    /// [#validate] checks these baselines before [#apply] publishes the changes.
    static final class MapWriteSet {
        static final class PendingOp {
            final Object value;
            final boolean remove;
            final long baseVersion;
            final boolean guest;

            PendingOp(Object value, boolean remove, long baseVersion, boolean guest) {
                this.value = value;
                this.remove = remove;
                this.baseVersion = baseVersion;
                this.guest = guest;
            }
        }

        private final GlobalStore store;
        private final Map<String, PendingOp> ops = new LinkedHashMap<>();
        private volatile boolean cleared;
        private long clearBaseEpoch;

        MapWriteSet(GlobalStore store) {
            this.store = store;
        }

        boolean hasWrites() {
            synchronized (store.owner.lock) {
                return cleared || !ops.isEmpty();
            }
        }

        Object effectiveGet(String key) {
            synchronized (store.owner.lock) {
                PendingOp op = ops.get(key);
                if (op != null) {
                    return op.remove ? null : op.value;
                }
                if (cleared) {
                    return null;
                }
                return store.rawGet(key);
            }
        }

        boolean effectiveContainsKey(String key) {
            synchronized (store.owner.lock) {
                PendingOp op = ops.get(key);
                if (op != null) {
                    return !op.remove;
                }
                if (cleared) {
                    return false;
                }
                return store.values.containsKey(key);
            }
        }

        /**
         * Snapshot of the effective contents: clear semantics merged with the write-set overrides,
         * copied out under the lock.
         */
        Map<String, Object> effectiveSnapshot() {
            synchronized (store.owner.lock) {
                Map<String, Object> out = new LinkedHashMap<>();
                if (!cleared) {
                    for (Map.Entry<String, Entry> entry : store.values.entrySet()) {
                        out.put(entry.getKey(), entry.getValue().value);
                    }
                }
                for (Map.Entry<String, PendingOp> op : ops.entrySet()) {
                    if (op.getValue().remove) {
                        out.remove(op.getKey());
                    } else {
                        out.put(op.getKey(), op.getValue().value);
                    }
                }
                return out;
            }
        }

        /// Records a value and returns the previous effective value.
        Object set(String key, Object value) {
            synchronized (store.owner.lock) {
                Object previous = effectiveGet(key);
                long base = ops.containsKey(key) ? ops.get(key).baseVersion : store.keyVersionUnlocked(key);
                ops.put(key, new PendingOp(value, false, base, GuestValues.isGuest(value)));
                return previous;
            }
        }

        /** Top-level delete: records a remove entry in the write set and returns the effective value before the delete. */
        Object delete(String key) {
            synchronized (store.owner.lock) {
                Object previous = effectiveGet(key);
                long base = ops.containsKey(key) ? ops.get(key).baseVersion : store.keyVersionUnlocked(key);
                ops.put(key, new PendingOp(null, true, base, false));
                return previous;
            }
        }

        /**
         * Top-level clear: marks the write set cleared, records the epoch baseline and drops the
         * write-set entries made before the clear.
         */
        void markClear() {
            synchronized (store.owner.lock) {
                this.cleared = true;
                this.clearBaseEpoch = store.epochUnlocked();
                this.ops.clear();
            }
        }

        /** Fails or cancels a candidate: discards the whole write set. Idempotent; it does not touch the committed store. */
        void discardOps() {
            synchronized (store.owner.lock) {
                ops.clear();
                cleared = false;
                clearBaseEpoch = 0L;
            }
        }

        /// Checks whether two candidates touch the same keys. A clear overlaps every write to its store.
        boolean overlaps(MapWriteSet other) {
            return store == other.store && hasWrites() && other.hasWrites()
                    && (cleared || other.cleared || ops.keySet().stream().anyMatch(other.ops::containsKey));
        }

        void validate() {
            for (Map.Entry<String, PendingOp> entry : ops.entrySet()) {
                long current = store.keyVersionUnlocked(entry.getKey());
                if (current != entry.getValue().baseVersion) {
                    throw new GlobalStateException("global-write-conflict",
                            store.scope + " key '" + entry.getKey() + "' was committed by another writer"
                                    + " during candidate preparation (base=" + entry.getValue().baseVersion
                                    + ", current=" + current + "); candidate fails, committed value retained");
                }
            }
            if (cleared && store.epochUnlocked() != clearBaseEpoch) {
                throw new GlobalStateException("global-write-conflict",
                        store.scope + " was committed by another writer during candidate preparation"
                                + " (clear base epoch=" + clearBaseEpoch + ", current=" + store.epochUnlocked()
                                + "); candidate fails, committed values retained");
            }
        }

        /// Publishes the validated write set while the caller holds the root lock.
        void apply(GenerationGlobals generation) {
            if (cleared) {
                store.rawClear();
            }
            for (Map.Entry<String, PendingOp> entry : ops.entrySet()) {
                PendingOp op = entry.getValue();
                if (op.remove) {
                    store.rawRemove(entry.getKey());
                } else {
                    store.rawPut(entry.getKey(), op.value, generation, op.guest);
                }
            }
            // Consume the write set so a second publish cannot replay it.
            ops.clear();
            cleared = false;
            clearBaseEpoch = 0L;
        }
    }

    private final GlobalStateStores owner;
    private final String scope;
    private final Map<String, Entry> values = new LinkedHashMap<>();
    private final Map<String, Long> keyVersions = new HashMap<>();
    private long epoch;

    GlobalStore(GlobalStateStores owner, String scope) {
        this.owner = owner;
        this.scope = scope;
    }

    public String scope() {
        return scope;
    }

    // ---- Reading committed state (Java-side readers and view delegates; under the root lock, see the class Javadoc) ----

    public Object get(String key) {
        synchronized (owner.lock) {
            return rawGet(key);
        }
    }

    public boolean containsKey(String key) {
        synchronized (owner.lock) {
            return values.containsKey(key);
        }
    }

    public int size() {
        synchronized (owner.lock) {
            return values.size();
        }
    }

    public boolean isEmpty() {
        synchronized (owner.lock) {
            return values.isEmpty();
        }
    }

    public Set<String> keys() {
        synchronized (owner.lock) {
            return new LinkedHashSet<>(values.keySet());
        }
    }

    /**
     * Committed version of the key (0 for a key that was never written); the baseline read point
     * of the conflict preflight.
     */
    public long keyVersion(String key) {
        synchronized (owner.lock) {
            return keyVersions.getOrDefault(key, 0L);
        }
    }

    /**
     * Committed epoch of the store, incremented on every committed change; the conflict baseline
     * read point of a candidate clear.
     */
    public long epoch() {
        synchronized (owner.lock) {
            return epoch;
        }
    }

    // ---- Direct writes from Java (the public path of "other writers": plugins and tests write
    // through root.globalState()) ----

    public Object put(String key, Object value) {
        synchronized (owner.lock) {
            return rawPut(key, value, null, GuestValues.isGuest(value));
        }
    }

    public Object remove(String key) {
        synchronized (owner.lock) {
            return rawRemove(key);
        }
    }

    public void clear() {
        synchronized (owner.lock) {
            rawClear();
        }
    }

    /** Batch write from Java: a convenience method whose per-key version semantics match {@link #put}. */
    public void putAll(Map<String, ?> map) {
        if (map == null) return;
        synchronized (owner.lock) {
            for (Map.Entry<String, ?> entry : map.entrySet()) {
                rawPut(entry.getKey(), entry.getValue(), null, GuestValues.isGuest(entry.getValue()));
            }
        }
    }

    // ---- Unlocked primitives (the caller must already hold owner.lock; used by generation
    // views and the publish path) ----

    Object rawGet(String key) {
        Entry entry = values.get(key);
        return entry == null ? null : entry.value;
    }

    Set<String> keysUnlocked() {
        return new LinkedHashSet<>(values.keySet());
    }

    /** The lock of the root state domain that owns this store; views and write sets read committed state under it. */
    Object ownerLock() {
        return owner.lock;
    }

    /**
     * Direct commit for the view of an active (non-transactional) generation: publishes
     * immediately and bumps the version immediately.
     */
    Object rawPut(String key, Object value, GenerationGlobals generation, boolean guest) {
        owner.assertOpen();
        Entry previous = values.put(key, new Entry(value, generation, guest));
        bump(key);
        return previous == null ? null : previous.value;
    }

    Object rawRemove(String key) {
        owner.assertOpen();
        Entry previous = values.remove(key);
        if (previous != null) {
            bump(key);
            return previous.value;
        }
        return null;
    }

    void rawClear() {
        owner.assertOpen();
        for (String key : values.keySet()) {
            keyVersions.merge(key, 1L, Long::sum);
        }
        values.clear();
        epoch++;
    }

    long keyVersionUnlocked(String key) {
        return keyVersions.getOrDefault(key, 0L);
    }

    long epochUnlocked() {
        return epoch;
    }

    /// Evicts guest values still owned by the closing generation.
    void evictGuestOwned(GenerationGlobals generation) {
        if (generation == null) return;
        synchronized (owner.lock) {
            List<String> toRemove = new ArrayList<>();
            for (Map.Entry<String, Entry> entry : values.entrySet()) {
                if (generation.equals(entry.getValue().owner) && entry.getValue().guest) {
                    toRemove.add(entry.getKey());
                }
            }
            for (String key : toRemove) {
                values.remove(key);
                // Pending candidates must detect eviction as a committed change.
                bump(key);
            }
        }
    }

    /** Root close: releases all state; afterwards the store of this root is not used any more. */
    void release() {
        synchronized (owner.lock) {
            values.clear();
            keyVersions.clear();
            epoch = 0L;
        }
    }

    private void bump(String key) {
        keyVersions.merge(key, 1L, Long::sum);
        epoch++;
    }
}
