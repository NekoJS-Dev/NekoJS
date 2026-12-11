package com.tkisor.nekojs.probe2.ir.transform;

import com.tkisor.nekojs.probe2.ir.type.JavaType;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;

/// Redirects how one Java type maps into the IR type model.
///
/// Overrides are consulted before the built-in mapping. Those that declare a [TargetType] are only
/// tested against types of that shape, which is cheaper than filtering by inheritance; the others
/// are tested against every type.
///
/// The hook takes no context on purpose. It answers "what does this Java type become", which is a
/// pure function of the type. A plugin that needs to differ by position has the declaration in
/// [IrTransformer] instead, where the position is known.
public interface TypeAdapterOverride {

    /// @return `true` when [#map] should handle `type`
    boolean test(Type type);

    /// @return the replacement type; never `null`
    JavaType map(Type type);

    /// Restricts this override to one type shape.
    ///
    /// @return the shape this override applies to, or `null` to be tested against every type
    @Nullable
    default TargetType target() {
        return null;
    }

    /// The shapes a `java.lang.reflect.Type` can take.
    ///
    /// [ARRAY] covers both array classes and [java.lang.reflect.GenericArrayType]: a plugin that
    /// cares about arrays should not have to know which of the two reflection produced.
    enum TargetType {
        CLASS,
        ARRAY,
        WILDCARD,
        VARIABLE,
        PARAMETERIZED
    }
}
