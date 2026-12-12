package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/// A literal type: the single-value type of `3`, `"hi"`, `true` or `null`.
///
/// A literal is not a Java type, it is a value the declaration accepts, so [#erasedClass] is
/// `null` rather than the wrapper class of the value.
public final class LiteralType implements Type {
    /// One of `String`, `Number`, `Boolean`, `Character`, or `null`.
    @Nullable
    public final Object value;

    /// @throws IllegalArgumentException if `value` is not a supported literal
    public LiteralType(@Nullable Object value) {
        if (value != null
            && !(value instanceof String)
            && !(value instanceof Number)
            && !(value instanceof Boolean)
            && !(value instanceof Character)) {
            throw new IllegalArgumentException("unsupported literal value: " + value.getClass().getName());
        }
        this.value = value;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof LiteralType other && Objects.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(LiteralType.class, value);
    }

    @Override
    public String toString() {
        return "LiteralType[" + value + "]";
    }
}
