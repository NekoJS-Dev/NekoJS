package com.tkisor.nekojs.probe2.ir.type;

/// A type that originates from Java reflection, which is exactly the set of types that erase to a
/// JVM `Class`.
///
/// This is a predicate rather than a container: anything that cannot be erased — [AndType],
/// [OrType], [LiteralType], [RawType] — must not implement it. That is what keeps synthetic IR
/// constructible without loading any class: a plugin that needs to name a type it cannot load
/// uses [RawType] instead of pretending to be a `JavaType`.
public interface JavaType extends Type {

    /// Erasure of this type, as defined by JLS 4.6. Never `null`.
    ///
    /// Note the asymmetry with the represented type: `List<String>` erases to `List`, and
    /// `T[]` with `T extends Number` erases to `Number[]`. For a wildcard, which is a type
    /// argument rather than a type, this returns the erasure of its upper bound, so
    /// `? super String` yields `Object`.
    Class<?> erasedClass();
}
