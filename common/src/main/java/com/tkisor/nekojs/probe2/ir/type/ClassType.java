package com.tkisor.nekojs.probe2.ir.type;

import java.util.Objects;

/// A named Java class or interface, carrying no generic arguments.
///
/// For array class, see [ArrayType]
public final class ClassType implements Type {
    public Class<?> clazz;

    public ClassType(Class<?> clazz) {
        if (clazz.isArray()) {
            throw new IllegalArgumentException("array class used for constructing ClassType");
        }
        this.clazz = Objects.requireNonNull(clazz, "clazz == null");
    }

    @Override
    public Class<?> erasedClass() {
        return clazz;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ClassType other && clazz == other.clazz;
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
