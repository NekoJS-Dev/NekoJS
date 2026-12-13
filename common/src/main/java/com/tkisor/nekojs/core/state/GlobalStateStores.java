package com.tkisor.nekojs.core.state;

import com.tkisor.nekojs.api.ScriptType;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/// Each runtime root owns private stores per [ScriptType] and one shared store.
/// Both survive reloads and world switches until [#closeAll()]. Closing a generation
/// evicts its guest values, not the stores. Sharing does not synchronize over the network.
///
/// [GenerationGlobals] coordinates writes and [CandidateStatePlan] publication.
public final class GlobalStateStores {

    /**
     * The lock shared by the whole root state domain. Every store read/write and every joint
     * publish runs under it (see GlobalStore).
     */
    final Object lock = new Object();

    private final EnumMap<ScriptType, GlobalStore> privateStores = new EnumMap<>(ScriptType.class);
    private final Map<String, GlobalStore> packStores = new LinkedHashMap<>();
    private final GlobalStore sharedStore = new GlobalStore(this, "shared");
    private volatile boolean closed;

    /** The private global store of this type, created on demand; generations of the same type share it. */
    public GlobalStore storeFor(ScriptType type) {
        assertOpen();
        synchronized (lock) {
            return privateStores.computeIfAbsent(type, t -> new GlobalStore(this, "global:" + t.name));
        }
    }

    /// Returns the store shared by all script types in this root.
    public GlobalStore sharedStore() {
        assertOpen();
        return sharedStore;
    }

    /**
     * Creates the holder of a generation's global/shared views.
     *
     * @param transactional {@code true} creates a candidate generation (top-level writes go into
     *                      the write set and are published only on commit); {@code false} creates
     *                      an active, non-transactional generation (top-level writes commit
     *                      directly)
     */
    public GenerationGlobals newGeneration(ScriptType type, boolean transactional) {
        assertOpen();
        return new GenerationGlobals(this, type, transactional);
    }

    /** Opt-in pack state is isolated by source instance and type; shared retains its root owner. */
    public GenerationGlobals newPackGeneration(ScriptType type, String instance, boolean transactional) {
        synchronized (lock) {
            assertOpen();
            GlobalStore store = packStores.computeIfAbsent(type.name + ":" + instance,
                    key -> new GlobalStore(this, "pack:" + key));
            return new GenerationGlobals(this, type, transactional, store);
        }
    }

    /** World and connection teardown release their private state after borrowers stop. */
    public void releasePackScope(String scope) {
        synchronized (lock) {
            packStores.entrySet().removeIf(entry -> {
                if (!entry.getKey().contains(":" + scope + ":")) return false;
                entry.getValue().release(); return true;
            });
        }
    }

    /** Root close: releases all state. Afterwards every write entry point of these stores is rejected. */
    public void closeAll() {
        closed = true;
        synchronized (lock) {
            for (GlobalStore store : privateStores.values()) {
                store.release();
            }
            privateStores.clear();
            packStores.values().forEach(GlobalStore::release);
            packStores.clear();
            sharedStore.release();
        }
    }

    /** Test/diagnostic probe: whether the stores were already released by root close. */
    public boolean isClosed() {
        return closed;
    }

    void assertOpen() {
        if (closed) {
            throw new IllegalStateException("GlobalStateStores already released by root close");
        }
    }
}
