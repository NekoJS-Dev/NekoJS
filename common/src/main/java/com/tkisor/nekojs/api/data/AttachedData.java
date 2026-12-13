package com.tkisor.nekojs.api.data;

import java.util.HashMap;

/// In-memory state initialized on first access to `host.data`.
/// Use `pdata` for state that must survive a restart.
///
/// @param <T> host type
public class AttachedData<T> extends HashMap<String, Object> {
    private static final long serialVersionUID = 1L;

    // Do not silently discard a non-serializable host by marking this field transient.
    @SuppressWarnings("serial")
    private final T parent;

    public AttachedData(T parent) {
        this.parent = parent;
    }

    /** Returns the host object this container is attached to. */
    public T getParent() {
        return parent;
    }

    /** Alias for {@link #put(Object, Object)} that reads better from scripts. */
    public void add(String key, Object data) {
        put(key, data);
    }
}
