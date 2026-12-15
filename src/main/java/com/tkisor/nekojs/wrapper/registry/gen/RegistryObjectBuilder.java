package com.tkisor.nekojs.wrapper.registry.gen;
//~ mc_legacy_api

import java.util.function.Supplier;

import net.minecraft.resources.Identifier;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;

/// Base builder for registry objects. Script property assignments and explicit setter
/// calls must use the same setter for validation and normalization. Keep `id` read-only
/// and use [#get()] for lazy references between registries.
///
/// @param <T> object type held by the registry
public abstract class RegistryObjectBuilder<T> implements Supplier<T> {

    /** Object id, including the namespace. */
    public final Identifier id;

    private T built;

    /** Freezes definition state before the repository accepts it. */
    void freezeDefinition() {}

    protected RegistryObjectBuilder(Identifier id) {
        this.id = id;
    }

    /// Constructs the registry object. Use [#get()] to reuse the result.
    public abstract T build();

    /// Builds the object on first access and caches it for subsequent references.
    @Override
    public final T get() {
        if (built == null) {
            built = build();
        }
        return built;
    }

    /// Override to register derived objects in other registries.
    public void handleAdditionalObjects(AdditionalObjectRegistry registry) {
    }

    /** Target for additional registrations: appends derived objects to <b>other</b> registries. The event
     * repository implements it. */
    public interface AdditionalObjectRegistry {

        /**
         * Adds one derived registration. The target is a {@link net.minecraft.resources.ResourceKey}
         * rather than a live {@link net.minecraft.core.Registry} instance, because the derived entry
         * is delivered during the target registry's <b>own</b> platform pass and the target registry
         * may not exist yet while entries are being collected.
         */
        void additional(ResourceKey<? extends Registry<?>> registry,
                Identifier id, Supplier<?> supplier);
    }
}
