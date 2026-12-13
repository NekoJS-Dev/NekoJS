package com.tkisor.nekojs.core.state;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/// Per-context `global` or `shared` view. Implementing [Map] preserves GraalJS member access.
/// A transactional candidate reads its own top-level writes from [GlobalStore.MapWriteSet]
/// until commit or discard. Non-transactional writes go directly to the store.
///
/// Mutations inside shared objects cannot be rolled back. Replace the top-level value
/// when changes need to participate in the transaction.
public final class GlobalView implements Map<String, Object> {

    private final GenerationGlobals generation;
    private final GlobalStore store;
    private final GlobalStore.MapWriteSet writes; // null = non-transactional (commits directly)

    GlobalView(GenerationGlobals generation, GlobalStore store, GlobalStore.MapWriteSet writes) {
        this.generation = generation;
        this.store = store;
        this.writes = writes;
    }

    /** The namespace this view is bound to ({@code "global:<type>"} or {@code "shared"}); used for diagnostics. */
    public String scope() {
        return store.scope();
    }

    // ---- Top-level writes (the entry point of the transaction semantics) ----

    @Override
    public Object put(String key, Object value) {
        synchronized (store.ownerLock()) {
            if (writes != null && generation.isTransactional()) {
                return writes.set(key, value);
            }
            return store.rawPut(key, value, generation, GuestValues.isGuest(value));
        }
    }

    @Override
    public Object remove(Object key) {
        if (!(key instanceof String stringKey)) return null;
        synchronized (store.ownerLock()) {
            if (writes != null && generation.isTransactional()) {
                return writes.delete(stringKey);
            }
            return store.rawRemove(stringKey);
        }
    }

    @Override
    public void clear() {
        synchronized (store.ownerLock()) {
            if (writes != null && generation.isTransactional()) {
                writes.markClear();
                return;
            }
            store.rawClear();
        }
    }

    // ---- Reads (read-your-writes: a candidate checks the write set before the committed store) ----

    @Override
    public Object get(Object key) {
        if (!(key instanceof String stringKey)) return null;
        synchronized (store.ownerLock()) {
            if (writes != null && generation.isTransactional()) {
                return writes.effectiveGet(stringKey);
            }
            return store.rawGet(stringKey);
        }
    }

    @Override
    public boolean containsKey(Object key) {
        if (!(key instanceof String stringKey)) return false;
        synchronized (store.ownerLock()) {
            if (writes != null && generation.isTransactional()) {
                return writes.effectiveContainsKey(stringKey);
            }
            return store.containsKey(stringKey);
        }
    }

    @Override
    public int size() {
        return effectiveContents().size();
    }

    @Override
    public boolean isEmpty() {
        return effectiveContents().isEmpty();
    }

    // ---- The rest of the Map surface (snapshot semantics; interop only uses get/put/remove/clear,
    // these exist for Java callers) ----

    @Override
    public Set<String> keySet() {
        return new LinkedHashSet<>(effectiveContents().keySet());
    }

    @Override
    public Collection<Object> values() {
        return effectiveContents().values();
    }

    @Override
    public Set<Map.Entry<String, Object>> entrySet() {
        return effectiveContents().entrySet();
    }

    @Override
    public void putAll(Map<? extends String, ?> m) {
        if (m == null) return;
        for (Map.Entry<? extends String, ?> entry : m.entrySet()) {
            put(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public boolean containsValue(Object value) {
        return effectiveContents().containsValue(value);
    }

    /**
     * Snapshot of the effective contents: the write-set overrides merged with the clear semantics,
     * copied out under the lock so no internal structure leaks.
     */
    private Map<String, Object> effectiveContents() {
        synchronized (store.ownerLock()) {
            if (writes != null && generation.isTransactional()) {
                return writes.effectiveSnapshot();
            }
            Map<String, Object> out = new HashMap<>();
            for (String key : store.keysUnlocked()) {
                out.put(key, store.rawGet(key));
            }
            return out;
        }
    }
}
