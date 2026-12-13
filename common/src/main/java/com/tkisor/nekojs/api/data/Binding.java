package com.tkisor.nekojs.api.data;

import com.tkisor.nekojs.api.ScriptType;

import java.util.Objects;

/// @author ZZZank
public interface Binding {
    static Binding of(String name, Object value) {
        return new SimpleBinding(name, value);
    }

    /// Specify the script-visible [#valueType()] when reflection cannot see dynamic members,
    /// for example on a [graal.graalvm.polyglot.proxy.ProxyObject] delegate.
    static Binding of(String name, Object value, Class<?> valueType) {
        return new TypedBinding(name, value, valueType);
    }

    String name();

    Object value();

    default Class<?> valueType() {
        var value = value();
        return value == null ? Void.class : value instanceof Class<?> c ? c : value.getClass();
    }

    /// Invoked when reloading script
    default void close(ScriptType scriptType) {
    }

    record SimpleBinding(String name, Object value) implements Binding {
        public SimpleBinding {
            Objects.requireNonNull(name, "name == null");
        }
    }

    /// Same as [SimpleBinding], but carries [valueType] explicitly and overrides the interface
    /// default of `value.getClass()`.
    record TypedBinding(String name, Object value, Class<?> valueType) implements Binding {
        public TypedBinding {
            Objects.requireNonNull(name, "name == null");
            Objects.requireNonNull(valueType, "valueType == null");
        }
    }
}
