package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.Nullable;

import java.lang.reflect.ParameterizedType;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// A parameterized use of [base], such as `Map<String, Object>`.
///
/// @see ParameterizedType
public final class ParamType implements Type {
    public Type base;
    public List<Type> params;
    /// Declaring type for a parameterized nested type, `null` for top-level types.
    @Nullable
    public Type owner;

    public ParamType(Type base, List<Type> params, @Nullable Type owner) {
        this.base = Objects.requireNonNull(base, "base == null");
        this.params = List.copyOf(Objects.requireNonNull(params, "params == null"));
        this.owner = owner;
    }

    /// @return the base's erasure — arguments never change which class a parameterized type is
    @Override
    public @Nullable Class<?> erasedClass() {
        return base.erasedClass();
    }

    @Override
    public void forEachChild(Consumer<? super Type> sink) {
        if (owner != null) {
            sink.accept(owner);
        }
        sink.accept(base);
        params.forEach(sink);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ParamType other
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
