package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.Nullable;

import java.lang.reflect.ParameterizedType;
import java.util.List;
import java.util.Objects;

/// A parameterized use of [base], such as `Map<String, Object>`.
///
/// @see ParameterizedType
public final class JavaParameterizedType implements JavaType {
    public JavaType base;
    public List<JavaType> params;
    /// Declaring type for a parameterized nested type, `null` for top-level types.
    @Nullable
    public JavaType owner;

    public JavaParameterizedType(JavaType base, List<JavaType> params, @Nullable JavaType owner) {
        this.base = Objects.requireNonNull(base, "base == null");
        this.params = List.copyOf(Objects.requireNonNull(params, "params == null"));
        this.owner = owner;
    }

    @Override
    public Class<?> erasedClass() {
        return base.erasedClass();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof JavaParameterizedType other
            && Objects.equals(this.base, other.base)
            && Objects.equals(this.params, other.params)
            && Objects.equals(this.owner, other.owner);
    }

    @Override
    public int hashCode() {
        return Objects.hash(base, params, owner);
    }

    @Override
    public String toString() {
        return base + "<" + params + ">";
    }
}
