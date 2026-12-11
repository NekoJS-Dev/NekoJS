package com.tkisor.nekojs.probe2.ir.type;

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
}
