package com.tkisor.nekojs.probe.ir;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.surface.ApiTypeRef;

import java.lang.reflect.Type;

/// Pairs a language-neutral [ApiTypeRef] with the reflected Java [Type], if any.
/// Python renders [#ref]. For unmodified slots, TypeScript can use [#sourceType]
/// or explicit input and output metadata. A `modify_type` override takes precedence
/// and renders [#ref] instead. Synthetic members have no Java source type.
public final class TypeSlot {
    public final Type sourceType;   // Original Java type; null for synthetic members
    public ApiTypeRef ref;          // Language-neutral type, never null
    /** Explicit input metadata for the TypeScript backend. */
    public AdapterInputShape inputShape;
    /** Explicit TypeScript output expression; other backends retain the Java type. */
    public String outputTypeScript;
    public boolean overridden;      // modify_type has changed ref

    public TypeSlot(Type sourceType, ApiTypeRef ref) {
        this.sourceType = sourceType;
        this.ref = ref;
    }

    public static TypeSlot of(Type sourceType, ApiTypeRef ref) {
        return new TypeSlot(sourceType, ref);
    }
}
