package com.tkisor.nekojs.probe2.ir.type;

import java.util.Objects;

/// A named Java class or interface, carrying no generic arguments.
public final class JavaClassType implements JavaType {
    public Class<?> clazz;

    public JavaClassType(Class<?> clazz) {
        this.clazz = Objects.requireNonNull(clazz, "clazz == null");
    }

    @Override
    public Class<?> erasedClass() {
        return clazz;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof JavaClassType other && clazz == other.clazz;
    }

    @Override
    public int hashCode() {
        return clazz.hashCode();
    }

    @Override
    public String toString() {
        return clazz.getName();
    }
}
