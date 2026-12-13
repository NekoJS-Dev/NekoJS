package com.tkisor.nekojs.core.lifecycle;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/// The shared registry keeps process-wide markers across script reloads, not restarts.
/// Only one concurrent call to [#runOnce(String)] can claim an unmarked key.
public final class OnceRegistry {

    /** Shared instance for every ScriptType's {@code once} binding; markers live for the whole process. */
    public static final OnceRegistry SHARED = new OnceRegistry();

    private final Set<String> markers = ConcurrentHashMap.newKeySet();

    /**
     * Atomic check-and-set: the first call with a key records the marker and returns {@code true}, so
     * the caller runs the callback. Every later call returns {@code false}.
     */
    public boolean runOnce(String key) {
        return markers.add(resolveKey(key));
    }

    /** Returns whether the marker for this key exists, meaning {@link #runOnce} already returned true for it. */
    public boolean has(String key) {
        return markers.contains(resolveKey(key));
    }

    /** Removes the marker for one key, so the next {@link #runOnce} returns true again. Returns whether it existed. */
    public boolean clear(String key) {
        return markers.remove(resolveKey(key));
    }

    /** Clears every marker, so all keys return true again on their next {@link #runOnce} call. */
    public void clearAll() {
        markers.clear();
    }

    /** Number of markers currently held. */
    public int size() {
        return markers.size();
    }

    /// Validates a nonblank key and returns it unchanged. Keys are shared across scripts.
    public String resolveKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("once() key must be a non-blank string");
        }
        return key;
    }
}
