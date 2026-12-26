package com.tkisor.nekojs.script.prop;

import org.jetbrains.annotations.ApiStatus;
import com.tkisor.nekojs.api.plugin.BootstrapRollback;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/// Registry of script header properties. Owns the slot ordinals for properties registered into it.
public interface ScriptPropertyRegistry {

    void register(ScriptProperty<?> property);

    Map<String, ScriptProperty<?>> view();

    /// Returns the zero-based slot index assigned to `property` in this registry, or `-1` when
    /// `property` is not registered.
    ///
    /// Implementations must guarantee that ordinals assigned to registered properties are
    /// monotonically stable and never reordered by subsequent registrations.
    default int ordinalOf(ScriptProperty<?> property) {
        if (property == null) {
            return -1;
        }
        int index = 0;
        for (ScriptProperty<?> candidate : view().values()) {
            if (candidate == property) {
                return index;
            }
            index++;
        }
        return -1;
    }

    @ApiStatus.Internal
    class Impl implements ScriptPropertyRegistry {
        private final Map<String, ScriptProperty<?>> all = new LinkedHashMap<>();
        private final Map<ScriptProperty<?>, Integer> ordinals = new IdentityHashMap<>();
        private volatile boolean frozen;

        @Override
        public synchronized void register(ScriptProperty<?> property) {
            Objects.requireNonNull(property, "property");
            if (frozen) {
                throw new IllegalStateException("Script property registry is frozen after plugin bootstrap");
            }
            if (all.containsKey(property.name)) {
                throw new IllegalArgumentException(String.format("property '%s' already registered", property.name));
            }
            int index = all.size();
            BootstrapRollback.onFailure(() -> {
                synchronized (this) {
                    all.remove(property.name, property);
                    ordinals.remove(property);
                }
            });
            all.put(property.name, property);
            ordinals.put(property, index);
        }

        public synchronized void freeze() {
            if (!frozen) BootstrapRollback.onFailure(() -> frozen = false);
            frozen = true;
        }

        @Override
        public synchronized Map<String, ScriptProperty<?>> view() {
            return Collections.unmodifiableMap(new LinkedHashMap<>(all));
        }

        @Override
        public synchronized int ordinalOf(ScriptProperty<?> property) {
            if (property == null) {
                return -1;
            }
            return ordinals.getOrDefault(property, -1);
        }
    }
}
