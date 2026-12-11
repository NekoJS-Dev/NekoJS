package com.tkisor.nekojs.probe2.ir.type;

/// The root of the type expression hierarchy used by declaration positions.
///
/// The hierarchy is open on purpose. [JavaType] covers the types that come from Java reflection,
/// while intersection, union, literals and raw text are language-independent forms that no JVM
/// class can express. Plugins may add further kinds without touching NekoJS.
///
/// Formatting is not part of this hierarchy: a backend decides how a `Type` is rendered.
public interface Type {
}
