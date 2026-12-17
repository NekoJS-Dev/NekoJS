package com.tkisor.nekojs.probe2.ir.type;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/// The walker behind [Type#visit]: one instance per walk, handed to every node as its `sink`.
///
/// It exists so that the walk allocates once instead of once per node — a capturing lambda would be
/// a new object at every [Type#forEachChild] call — and so that the visited set has exactly one
/// owner. [#accept] is the only place a node enters the walk; a node that recursed on its own would
/// restart the walk with a fresh set and turn a cyclic bound back into infinite recursion.
///
/// A plain class, not a record. The visited set is mutated while the walk proceeds, so value
/// semantics would be a lie — and a dangerous one: a generated `equals`, `hashCode` or `toString`
/// would traverse the set, and a type that contains itself (`array.component = array`) would
/// overflow the stack in any of the three. A debugger calling `toString` on a walker is exactly the
/// moment someone is trying to understand a cycle.
final class TypeVisitor implements Consumer<Type> {

    private final Consumer<? super Type> action;

    /// Identity-keyed: two structurally equal nodes are still two nodes, and a node must be cut by
    /// presence, not by equality — which is also what keeps a cyclic graph traversable.
    private final Set<Type> seen = Collections.newSetFromMap(new IdentityHashMap<>());

    TypeVisitor(Consumer<? super Type> action) {
        this.action = Objects.requireNonNull(action, "action == null");
    }

    @Override
    public void accept(Type type) {
        if (!seen.add(type)) {
            return;
        }
        action.accept(type);
        type.forEachChild(this);
    }
}
