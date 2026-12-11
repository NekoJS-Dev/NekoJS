package com.tkisor.nekojs.holder;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Lazy HolderSet that matches registry ids against a regular expression (the {@code /regex/}
 * syntax). Runtime matching only; no codec is registered.
 */
public final class RegexHolderSet<T> extends LazyFilteredHolderSet<T> {
    private final Pattern pattern;

    public RegexHolderSet(HolderLookup.RegistryLookup<T> lookup, Pattern pattern) {
        super(lookup);
        this.pattern = pattern;
    }

    @Override
    protected List<Holder<T>> computeContents() {
        return lookup.listElements()
//? if >=26 {
            .filter(ref -> pattern.matcher(ref.key().identifier().toString()).find())
//?} else {
            /*.filter(ref -> pattern.matcher(ref.key().location().toString()).find())
*///?}
            .<Holder<T>>map(ref -> ref)
            .toList();
    }
}
