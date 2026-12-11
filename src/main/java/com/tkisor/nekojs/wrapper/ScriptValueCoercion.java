package com.tkisor.nekojs.wrapper;

import com.tkisor.nekojs.core.bridge.ScriptNumberCoercion;
import graal.graalvm.polyglot.Value;

import java.lang.reflect.InvocationTargetException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Shared GraalJS value coercion and reflective invocation error helpers used by
 * {@link com.tkisor.nekojs.wrapper.registry.gen.BuilderSurface} and
 * {@link com.tkisor.nekojs.wrapper.event.server.ModificationViewSurface}.
 */
public final class ScriptValueCoercion {
    private ScriptValueCoercion() {}

    /**
     * Converts a JS value to a Java parameter type, naming {@code what} and the expected type in
     * error messages. Numeric types normalize through {@link ScriptNumberCoercion}.
     */
    public static Object coerce(Value value, Class<?> target, String what,
                                Function<Value, Consumer<Object>> consumerFactory) {
        return coerce(value, target, what, consumerFactory, null);
    }

    /**
     * Converts a JS value to a Java parameter type, optionally unwrapping a {@code ProxyObject}
     * before checking host-object assignability.
     */
    public static Object coerce(Value value, Class<?> target, String what,
                                Function<Value, Consumer<Object>> consumerFactory,
                                UnaryOperator<Object> proxyUnwrapper) {
        if (Consumer.class.isAssignableFrom(target) && value.canExecute()) {
            return consumerFactory.apply(value);
        }
        if (value.isNull()) {
            if (target.isPrimitive()) {
                throw new IllegalArgumentException(what + ": null is not a valid " + target.getSimpleName());
            }
            return null;
        }
        if (target == int.class || target == Integer.class) {
            return ScriptNumberCoercion.toInt(value, what);
        }
        if (target == long.class || target == Long.class) {
            return ScriptNumberCoercion.toLong(value, what);
        }
        if (target == float.class || target == Float.class) {
            return ScriptNumberCoercion.toFloat(value, what);
        }
        if (target == double.class || target == Double.class) {
            requireNumber(value, what);
            return value.asDouble();
        }
        if (target == boolean.class || target == Boolean.class) {
            if (!value.isBoolean()) {
                throw new IllegalArgumentException(what + " expects a boolean");
            }
            return value.asBoolean();
        }
        if (target == String.class || target == CharSequence.class) {
            if (!value.isString()) {
                throw new IllegalArgumentException(what + " expects a string");
            }
            return value.asString();
        }
        if (target == Object.class) {
            return value.isString() ? value.asString() : value.as(Object.class);
        }
        Object host = unwrapHost(value, proxyUnwrapper);
        if (host != null && target.isInstance(host)) {
            return host;
        }
        try {
            return value.as(target);
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    what + " expects " + target.getSimpleName() + " but the value cannot be converted", e);
        }
    }

    public static void requireNumber(Value value, String what) {
        if (!value.isNumber()) {
            throw new IllegalArgumentException(what + " expects a number");
        }
    }

    public static RuntimeException asInvocationError(String member, InvocationTargetException e) {
        Throwable cause = e.getCause();
        return cause instanceof RuntimeException runtime ? runtime
                : new IllegalArgumentException("member '" + member + "' failed: " + cause, cause);
    }

    private static Object unwrapHost(Value value, UnaryOperator<Object> proxyUnwrapper) {
        if (proxyUnwrapper != null && value.isProxyObject()) {
            return proxyUnwrapper.apply(value.asProxyObject());
        }
        return value.isHostObject() ? value.asHostObject() : null;
    }
}
