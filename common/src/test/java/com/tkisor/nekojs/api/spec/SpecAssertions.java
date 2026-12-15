package com.tkisor.nekojs.api.spec;

import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SpecAssertions {
    private SpecAssertions() {}

    static <T> void assertDefaultSentinels(Class<T> spec, T instance) {
        for (Method method : spec.getDeclaredMethods()) {
            if (!method.getName().startsWith("neko$")) continue;
            assertTrue(method.isDefault(), () -> method + " should be default");

            Class<?>[] types = method.getParameterTypes();
            Object[] args = new Object[types.length];
            for (int i = 0; i < types.length; i++) {
                if (types[i].isPrimitive()) args[i] = Array.get(Array.newInstance(types[i], 1), 0);
            }
            Throwable cause = assertThrows(InvocationTargetException.class,
                    () -> method.invoke(instance, args), method::toString);
            while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            assertInstanceOf(UnsupportedOperationException.class, cause, method::toString);
        }
    }
}
