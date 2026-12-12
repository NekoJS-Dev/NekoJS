package com.tkisor.nekojs.probe2.ir.type;

import java.util.Objects;
import java.util.function.Consumer;
import org.jetbrains.annotations.Nullable;

/// The root of the type expression hierarchy used by declaration positions.
///
/// The hierarchy is open on purpose: one node kind per shape, and plugins may add further kinds
/// without touching NekoJS. Every node declares its children as this type, so a container can hold
/// anything — an array of raw text, a class with a union argument — and no node claims more than it
/// knows itself.
///
/// Formatting is not part of this hierarchy: a backend decides how a `Type` is rendered.
public interface Type {
    /// Visits `type` in pre-order, the node itself first, and reports every node **instance** at
    /// most once.
    ///
    /// A variable's bounds are part of the walk, so the graph really is cyclic: `T extends
    /// Comparable<T>` points a bound back at the variable it bounds, and because the fields are
    /// mutable a transformer can close a cycle by hand as well. Both terminate here.
    ///
    /// The visited set is shared by the whole walk. Two consequences a caller should know:
    ///
    /// - a node reachable by two paths — the same `T` in `Map<T, T>` — is reported once, which is
    ///   what a collector wants; a consumer that needs one report per *occurrence* must walk on its
    ///   own;
    /// - this is not a filter: there is no way to skip a subtree, because the walk is the only
    ///   contract a plugin's node has to support.
    ///
    /// Child order is fixed and follows declaration order — array: its component; parameterized:
    /// owner, base, arguments; wildcard: upper bounds then lower bounds; intersection and union:
    /// their members; variable: its bounds.
    ///
    /// Static on purpose. A node kind supplies data — its immediate children through
    /// [#forEachChild] — and must not be able to replace the walk: an override could drop the
    /// visited set and silently reintroduce the recursion this exists to stop. [TypeVisitor] keeps
    /// the guard in one place, and makes a walk allocate once instead of once per node.
    ///
    /// Do not mutate the graph from `sink`: the fields are public and mutable, and a walk whose
    /// edges change underneath it is undefined.
    static void visit(Type type, Consumer<? super Type> sink) {
        Objects.requireNonNull(type, "type == null");
        new TypeVisitor(sink).accept(type);
    }

    /// The JVM class this type is seen as once the generic arguments are gone (JLS 4.6), or `null`
    /// when the type has no erasure.
    ///
    /// `null` is not "unknown": it says Java has no class for this shape, so a caller that compares
    /// declarations against reflection cannot do so for this type. [RawType], [OrType],
    /// [LiteralType] and [AndType] never have one, and a [ArrayType] or [VariableType] built around
    /// one of them does not either.
    ///
    /// Note the asymmetry with the represented type: `List<String>` erases to `List`, and `T[]` with
    /// `T extends Number` erases to `Number[]`. For a wildcard, which is a type argument rather than
    /// a type, this returns the erasure of its upper bound, so `? super String` yields `Object`.
    default @Nullable Class<?> erasedClass() {
        return null;
    }

    /// Reports the immediate children, in declaration order, with no guard and no self.
    ///
    /// This is the extension point a node implements, and the only thing a new node kind has to
    /// write. The default suits a leaf. [Type#visit] is the entry point consumers should use: it
    /// reports the node itself first, which this deliberately does not.
    ///
    /// Do not call [Type#visit] on a child from here: that would start a new walk with a new visited
    /// set, so a cyclic bound would recurse forever instead of being cut. Pass every child to `sink`
    /// and let the walker decide.
    default void forEachChild(Consumer<? super Type> sink) {
    }
}
