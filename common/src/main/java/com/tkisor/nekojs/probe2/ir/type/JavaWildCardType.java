package com.tkisor.nekojs.probe2.ir.type;

import java.lang.reflect.WildcardType;
import java.util.List;
import java.util.Objects;

/// A wildcard type argument, such as `? extends Number` or `? super String`.
///
/// @see WildcardType
public final class JavaWildCardType implements JavaType {
    public List<JavaType> upperBounds;
    public List<JavaType> lowerBounds;

    /// @throws IllegalArgumentException if `upperBounds` is empty
    public JavaWildCardType(List<JavaType> upperBounds, List<JavaType> lowerBounds) {
        Objects.requireNonNull(upperBounds, "upperBounds == null");
        Objects.requireNonNull(lowerBounds, "lowerBounds == null");
        if (upperBounds.isEmpty()) {
            throw new IllegalArgumentException("wildcard requires at least one upper bound");
        }
        this.upperBounds = List.copyOf(upperBounds);
        this.lowerBounds = List.copyOf(lowerBounds);
    }

    /// Erasure of the upper bound.
    ///
    /// A wildcard is a type argument rather than a type, so JLS 4.6 does not define its erasure.
    /// The upper bound is still the only useful nominal projection: `?` and `? super String` both
    /// yield `Object`, and `? extends Number` yields `Number`. Taking the lower bound instead
    /// would report `List<? super String>` as a relative of `List<String>`, which is wrong.
    @Override
    public Class<?> erasedClass() {
        return upperBounds.getFirst().erasedClass();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof JavaWildCardType other
            && upperBounds.equals(other.upperBounds)
            && lowerBounds.equals(other.lowerBounds);
    }

    @Override
    public int hashCode() {
        return Objects.hash(upperBounds, lowerBounds);
    }

    @Override
    public String toString() {
        return "JavaWildCardType[upperBounds=%s, lowerBounds=%s]".formatted(upperBounds, lowerBounds);
    }
}
