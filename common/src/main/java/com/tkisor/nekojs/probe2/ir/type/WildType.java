package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.Nullable;

import java.lang.reflect.WildcardType;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// A wildcard type argument, such as `? extends Number` or `? super String`.
///
/// @see WildcardType
public final class WildType implements Type {
    public List<Type> upperBounds;
    public List<Type> lowerBounds;

    /// @throws IllegalArgumentException if `upperBounds` is empty
    public WildType(List<Type> upperBounds, List<Type> lowerBounds) {
        Objects.requireNonNull(upperBounds, "upperBounds == null");
        Objects.requireNonNull(lowerBounds, "lowerBounds == null");
        if (upperBounds.isEmpty()) {
            throw new IllegalArgumentException("wildcard requires at least one upper bound");
        }
        this.upperBounds = List.copyOf(upperBounds);
        this.lowerBounds = List.copyOf(lowerBounds);
    }

    /// Erasure of the upper bound, `null` when that bound has none.
    ///
    /// A wildcard is a type argument rather than a type, so JLS 4.6 does not define its erasure.
    /// The upper bound is still the only useful nominal projection: `?` and `? super String` both
    /// yield `Object`, and `? extends Number` yields `Number`. Taking the lower bound instead
    /// would report `List<? super String>` as a relative of `List<String>`, which is wrong.
    @Override
    public @Nullable Class<?> erasedClass() {
        return upperBounds.getFirst().erasedClass();
    }

    @Override
    public void forEachChild(Consumer<? super Type> sink) {
        upperBounds.forEach(sink);
        lowerBounds.forEach(sink);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof WildType other
            && upperBounds.equals(other.upperBounds)
            && lowerBounds.equals(other.lowerBounds);
    }

    @Override
    public int hashCode() {
        return Objects.hash(upperBounds, lowerBounds);
    }

    @Override
    public String toString() {
        return "WildType[upperBounds=%s, lowerBounds=%s]".formatted(upperBounds, lowerBounds);
    }
}
