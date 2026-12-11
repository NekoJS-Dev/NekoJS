package com.tkisor.nekojs.holder;

import com.mojang.datafixers.util.Either;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.tags.TagKey;
import java.util.List;
import java.util.Optional;
//? if >=26 {
import java.util.stream.Stream;
//?}

/**
 * Base class for lazy, runtime-only {@link HolderSet.ListBacked} implementations that filter a
 * {@link HolderLookup.RegistryLookup} on first access and cache the resulting immutable list.
 */
public abstract class LazyFilteredHolderSet<T> extends HolderSet.ListBacked<T> {
    protected final HolderLookup.RegistryLookup<T> lookup;
    private List<Holder<T>> contents;

    protected LazyFilteredHolderSet(HolderLookup.RegistryLookup<T> lookup) {
        this.lookup = lookup;
    }

    protected abstract List<Holder<T>> computeContents();

    @Override
    protected final List<Holder<T>> contents() {
        if (contents == null) {
            contents = List.copyOf(computeContents());
        }
        return contents;
    }

    @Override
    public Either<TagKey<T>, List<Holder<T>>> unwrap() {
        return Either.right(contents());
    }

    @Override
    public Optional<TagKey<T>> unwrapKey() {
        return Optional.empty();
    }

    @Override
    public boolean contains(Holder<T> holder) {
        return contents().contains(holder);
    }

//? if >=26 {
    @Override
    public boolean isBound() {
        return contents != null;
    }

    @Override
    public Stream<Holder<T>> stream() {
        return contents().stream();
    }

    @Override
    public int size() {
        return contents().size();
    }
//?}
}
