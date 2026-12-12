package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.Nullable;

import java.lang.reflect.TypeVariable;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// A declared type variable, such as `T` in `class Box<T extends Number>`.
///
/// The declaration that owns this variable is deliberately not recorded. It cannot be resolved
/// while a declaration is being built — the adapter runs before the owning `ClassDecl.typeParams`
/// exists — and letting it take part in `equals` would make two structurally identical variables
/// unequal depending on wiring order, which is a non-determinism source. A backend that needs to
/// know which `T` this is resolves it from the declaration it is currently rendering.
///
/// # Self-referential bounds
/// A bound may name the variable it bounds, as in `T extends Comparable<T>`, so a resolved variable
/// can contain itself. [com.tkisor.nekojs.probe2.ir.transform.TypeAdapter] turns that into a cycle
/// in the graph instead of an infinite expansion, by publishing the node before it resolves the
/// bounds. Three properties below are consequences of that shape:
///
/// - [#equals] and [#hashCode] compare [#symbol], never [#bounds]. Hashing a cyclic bound does not
///   terminate — see `TypeAdapterTest#comparingACyclicVariableTerminates` — and bounds were never a
///   sound identity anyway. The price is that two `T`s declared by different classes are equal;
///   the owner is not recorded either, so nothing weaker is available.
/// - [#toString] prints the symbol only, for the same reason.
/// - [#bounds] is empty for a moment during mapping. Once generation is through it never is.
///
/// @see TypeVariable
public final class VariableType implements Type {
    public String symbol;

    /// Never empty once mapping has finished; see the class note about the transient state.
    public List<Type> bounds;

    /// A node whose bounds [com.tkisor.nekojs.probe2.ir.transform.TypeAdapter] fills in afterwards.
    ///
    /// The bounds are empty until then; this constructor exists for that publish-then-fill order.
    public VariableType(TypeVariable<?> source) {
        this(source.getName(), List.of(), true);
    }

    /// @throws IllegalArgumentException if `bounds` is empty
    public VariableType(String symbol, List<Type> bounds) {
        this(symbol, bounds, false);
    }

    /// @param pendingBounds allows the empty list that a cache-filled node starts with
    private VariableType(String symbol, List<Type> bounds, boolean pendingBounds) {
        Objects.requireNonNull(symbol, "symbol == null");
        Objects.requireNonNull(bounds, "bounds == null");
        if (!pendingBounds && bounds.isEmpty()) {
            throw new IllegalArgumentException("type variable requires at least one bound: " + symbol);
        }
        this.symbol = symbol;
        this.bounds = List.copyOf(bounds);
    }

    /// The erasure of the leftmost bound, as defined by JLS 4.6, or `null` when that bound has none.
    ///
    /// @throws IllegalStateException if the adapter has not filled [#bounds] yet, which only a
    ///     caller using this node before mapping finished can see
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

    @Override
    public boolean equals(Object obj) {
        return obj instanceof VariableType other && symbol.equals(other.symbol);
    }

    @Override
    public int hashCode() {
        return symbol.hashCode();
    }

    /// The symbol only: printing the bounds would not terminate on a self-referential variable.
    @Override
    public String toString() {
        return symbol;
    }
}
