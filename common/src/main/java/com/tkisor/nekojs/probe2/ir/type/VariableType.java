package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.Nullable;

import java.lang.reflect.TypeVariable;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// A declared type variable, such as `T` in `class Box<T extends Number>`.
///
/// [#symbol] is the name a declaration renders for it. [#bounds] holds the whole constraint,
/// including the implicit `Object` bound of a parameter written without `extends`: Java has no "no
/// bound" state, and erasure of a bare `T` is `Object`.
///
/// # Which variable is this
/// [#raw] identifies the variable the node stands for, so equality answers "the same `T`" rather
/// than "a `T` with the same name". `Outer<T>.Inner<T>` declares two variables called `T`, and a
/// method-level `T` shadowing a class-level one declares a third; all three stay distinct. A node
/// with no Java variable behind it has no such identity and is compared by [#symbol] only, which is
/// also all a synthetic node can offer.
///
/// A declaration uses one node for every occurrence of its variable, so a caller holding the
/// declaration never needs equality to recover "which `T` is this"; equality is for the nodes a
/// caller obtained twice or built itself.
///
/// @implNote A bound may name the variable it bounds (`T extends Comparable<T>`), so a node can
/// contain itself. [#equals], [#hashCode] and [#toString] therefore never read [#bounds], and
/// [#bounds] is empty until the type has been mapped — the one state in which [#erasedClass] throws
/// instead of answering.
///
/// @see TypeVariable
public final class VariableType implements Type {
    /// The name declarations render for this variable.
    ///
    /// A declaration may disambiguate it when two different variables would otherwise share a name,
    /// so the symbol is a label and not identity: [#raw] is.
    public String symbol;

    /// The declared variable this node stands for, `null` when it stands for none.
    public final @Nullable TypeVariable<?> raw;

    /// Never empty once mapping has finished; see the class note about the transient state.
    public List<Type> bounds;

    /// A node for `source`, with [#raw] set and the bounds filled in afterwards.
    ///
    /// @implNote The node is published before its bounds are resolved, so a self-referential bound
    /// becomes a cycle in the graph instead of an infinite expansion.
    public VariableType(TypeVariable<?> source) {
        Objects.requireNonNull(source, "source == null");
        this.raw = source;
        this.symbol = source.getName();
        this.bounds = List.of();
    }

    /// A node with no Java variable behind it, for a plugin that declares its own parameter.
    ///
    /// Two such nodes are equal when their symbols match.
    ///
    /// @throws IllegalArgumentException if `bounds` is empty
    public VariableType(String symbol, List<Type> bounds) {
        Objects.requireNonNull(symbol, "symbol == null");
        Objects.requireNonNull(bounds, "bounds == null");
        if (bounds.isEmpty()) {
            throw new IllegalArgumentException("type variable requires at least one bound: " + symbol);
        }
        this.raw = null;
        this.symbol = symbol;
        this.bounds = List.copyOf(bounds);
    }

    /// The erasure of the leftmost bound, as defined by JLS 4.6, or `null` when that bound has none.
    ///
    /// @throws IllegalStateException if this node's bounds are still empty, which only a caller
    ///     using the node before mapping finished can see
    @Override
    public @Nullable Class<?> erasedClass() {
        if (bounds.isEmpty()) {
            throw new IllegalStateException("VariableType.bounds not initialized yet");
        }
        return bounds.getFirst().erasedClass();
    }

    /// The bounds are the children, and one of them may point back here.
    @Override
    public void forEachChild(Consumer<? super Type> sink) {
        bounds.forEach(sink);
    }

    /// Equal when both sides stand for the same declared variable. Two nodes without one are equal
    /// when their symbols match, and neither of those is equal to a node that has one.
    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof VariableType other)) {
            return false;
        }
        if (raw != null && other.raw != null) {
            return raw.equals(other.raw);
        }
        return raw == null && other.raw == null && symbol.equals(other.symbol);
    }

    @Override
    public int hashCode() {
        return raw != null ? raw.hashCode() : symbol.hashCode();
    }

    /// The symbol only: printing the bounds would not terminate on a self-referential variable.
    @Override
    public String toString() {
        return symbol;
    }
}
