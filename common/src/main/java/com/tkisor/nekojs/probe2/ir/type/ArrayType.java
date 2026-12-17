package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Array;
import java.util.Objects;
import java.util.function.Consumer;

/// An array of [component].
public final class ArrayType implements Type {
    public Type component;

    public ArrayType(Type component) {
        this.component = Objects.requireNonNull(component, "component == null");
    }

    /// @throws IllegalArgumentException if `arrayClass` is not an array class
    public ArrayType(Class<?> arrayClass) {
        Objects.requireNonNull(arrayClass, "arrayClass == null");
        if (!arrayClass.isArray()) {
            throw new IllegalArgumentException("not an array class: " + arrayClass.getName());
        }
        this.component = new ClassType(arrayClass.getComponentType());
    }

    /// @return the array class of the component's erasure, `null` when the component has none
    @Override
    public @Nullable Class<?> erasedClass() {
        Class<?> element = component.erasedClass();
        return element == null ? null : Array.newInstance(element, 0).getClass();
    }

    public Type component() {
        return component;
    }

    @Override
    public void forEachChild(Consumer<? super Type> sink) {
        sink.accept(component);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ArrayType other && component.equals(other.component);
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
