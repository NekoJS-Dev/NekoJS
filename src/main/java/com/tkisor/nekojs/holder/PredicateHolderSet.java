package com.tkisor.nekojs.holder;

import graal.graalvm.polyglot.Value;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Lazy HolderSet that filters registry elements with a GraalJS predicate function (the
 * {@code {filter:(item)=>boolean}} syntax). {@link #contents()} walks the registry, maps each
 * holder to an argument object through {@code argumentMapper} (an ItemStack on the item side,
 * a FluidStack on the fluid side), runs the JS predicate and keeps the holders it accepts.
 * Runtime matching only, since a JS function cannot be serialized.
 */
public final class PredicateHolderSet<T> extends LazyFilteredHolderSet<T> {
    private final Value predicate;
    private final Function<Holder<T>, Object> argumentMapper;

    public PredicateHolderSet(HolderLookup.RegistryLookup<T> lookup, Value predicate, Function<Holder<T>, Object> argumentMapper) {
        super(lookup);
        this.predicate = predicate;
        this.argumentMapper = argumentMapper;
    }

    @Override
    protected List<Holder<T>> computeContents() {
        List<Holder<T>> list = new ArrayList<>();
        for (Holder<T> ref : lookup.listElements().<Holder<T>>map(r -> r).toList()) {
            Object arg = argumentMapper.apply(ref);
            Value result = predicate.execute(arg);
            if (result != null && result.isBoolean() && result.asBoolean()) {
                list.add(ref);
            }
        }
        return list;
    }
}
