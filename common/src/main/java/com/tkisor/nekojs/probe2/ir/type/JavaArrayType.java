package com.tkisor.nekojs.probe2.ir.type;

import java.lang.reflect.Array;
import java.util.Objects;

/// An array of [component].
public final class JavaArrayType implements JavaType {
    public JavaType component;

    /// Last component the erasure was computed for; compared by identity because [component] is a
    /// mutable field.
    private JavaType erasedFor;
    private Class<?> erased;

    public JavaArrayType(JavaType component) {
        this.component = Objects.requireNonNull(component, "component == null");
    }

    /// @throws IllegalArgumentException if `arrayClass` is not an array class
    public JavaArrayType(Class<?> arrayClass) {
        Objects.requireNonNull(arrayClass, "arrayClass == null");
        if (!arrayClass.isArray()) {
            throw new IllegalArgumentException("not an array class: " + arrayClass.getName());
        }
        this.component = new JavaClassType(arrayClass.getComponentType());
        this.erasedFor = component;
        this.erased = arrayClass;
    }

    @Override
    public Class<?> erasedClass() {
        JavaType current = component;
        if (current != erasedFor) {
            erased = Array.newInstance(current.erasedClass(), 0).getClass();
            erasedFor = current;
        }
        return erased;
    }

    public JavaType component() {
        return component;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof JavaArrayType other && component.equals(other.component);
    }

    @Override
    public int hashCode() {
        return component.hashCode();
    }

    @Override
    public String toString() {
        return component + "[]";
    }
}
