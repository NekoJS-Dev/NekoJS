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
    /// Visit the type itself and all "component"s of provided `type`.
    ///
    /// For simple types (e.g. [ClassType]), the type itself is visited. For complex types, its
    /// components, and the type itself, will be visited. Type itself is always visited before
    /// its components.
    ///
    /// The same instance is visited only once. For example, when visiting `T extends Comparable<T>`
    /// or `Map<T, T>`, `T` will only be visited once.
    ///
    /// Common types and visited types in addition to the type itself:
    /// | Type | Additional visited types |
    /// | - | - |
    /// | [ClassType] | - |
    /// | [LiteralType], [RawType] | - |
    /// | [ArrayType] | [ArrayType#component] |
    /// | [ParamType] | [ParamType#owner], [ParamType#base], and [ParamType#params] |
    /// | [WildType] | [WildType#upperBounds], [WildType#lowerBounds] |
    /// | [VariableType] | [VariableType#bounds] |
    /// | [AndType] | [AndType#members] |
    /// | [OrType] | [OrType#members] |
    ///
    /// There's no promise on a fixed, deterministic visit order, do not rely on that.
    ///
    /// Mutating `type` from inside the `action` is undefined behaviour, don't do that.
    static void visit(Type type, Consumer<? super Type> action) {
        Objects.requireNonNull(type, "type == null");
        if (type instanceof ClassType) {
            Objects.requireNonNull(action, "action == null");
            // skip visitor allocation for known simple type
            // important because referencing class directly is common in Java code
            action.accept(type);
        } else {
            new TypeVisitor(action).accept(type);
        }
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
    /// Do not call [Type#visit] on a child from here: that starts a second walk, which does not know
    /// what the first one already reported, so a cyclic bound would recurse forever instead of being
    /// cut. Pass every child to `sink` and let the walker decide.
    default void forEachChild(Consumer<? super Type> sink) {
    }
}
