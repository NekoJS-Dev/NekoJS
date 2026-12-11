package com.tkisor.nekojs.probe2.ir.type;

import java.lang.reflect.TypeVariable;
import java.util.List;
import java.util.Objects;

/// A declared type variable, such as `T` in `class Box<T extends Number>`.
///
/// The declaration that owns this variable is deliberately not recorded. It cannot be resolved
/// while a declaration is being built — the adapter runs before the owning `ClassDecl.typeParams`
/// exists — and letting it take part in `equals` would make two structurally identical variables
/// unequal depending on wiring order, which is a non-determinism source. A backend that needs to
/// know which `T` this is resolves it from the declaration it is currently rendering.
///
/// @see TypeVariable
public final class JavaVariableType implements JavaType {
    public String symbol;
    /// Never empty: `T` without an explicit bound still has `Object` as its bound.
    public List<JavaType> bounds;

    /// @throws IllegalArgumentException if `bounds` is empty
    public JavaVariableType(String symbol, List<JavaType> bounds) {
        this.symbol = Objects.requireNonNull(symbol, "symbol == null");
        Objects.requireNonNull(bounds, "bounds == null");
        if (bounds.isEmpty()) {
            throw new IllegalArgumentException("type variable requires at least one bound: " + symbol);
        }
        this.bounds = List.copyOf(bounds);
    }

    @Override
    public Class<?> erasedClass() {
        return bounds.getFirst().erasedClass();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof JavaVariableType other
            && symbol.equals(other.symbol)
            && bounds.equals(other.bounds);
    }

    @Override
    public int hashCode() {
        return Objects.hash(symbol, bounds);
    }

    @Override
    public String toString() {
        return "JavaVariableType[symbol=%s, bounds=%s]".formatted(symbol, bounds);
    }
}
