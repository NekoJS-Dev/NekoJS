package com.tkisor.nekojs.holder;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import java.util.List;

/**
 * Lazy HolderSet that filters a registry by namespace (the {@code @mod} syntax). The first
 * {@link #contents()} call walks the registry, filters by namespace and caches the result.
 * Used for runtime matching only; no codec is registered, so it never appears in recipe JSON.
 */
public final class NamespaceHolderSet<T> extends LazyFilteredHolderSet<T> {
    private final String namespace;

    public NamespaceHolderSet(HolderLookup.RegistryLookup<T> lookup, String namespace) {
        super(lookup);
        this.namespace = namespace;
    }

    @Override
    protected List<Holder<T>> computeContents() {
        return lookup.listElements()
//? if >=26 {
            .filter(ref -> ref.key().identifier().getNamespace().equals(namespace))
//?} else {
            /*.filter(ref -> ref.key().location().getNamespace().equals(namespace))
*///?}
            .<Holder<T>>map(ref -> ref)
            .toList();
    }
}
