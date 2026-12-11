package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.transform.TypeAdapter;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapterOverride;
import com.tkisor.nekojs.probe2.ir.type.JavaArrayType;
import com.tkisor.nekojs.probe2.ir.type.JavaClassType;
import com.tkisor.nekojs.probe2.ir.type.JavaParameterizedType;
import com.tkisor.nekojs.probe2.ir.type.JavaType;
import com.tkisor.nekojs.probe2.ir.type.JavaVariableType;
import com.tkisor.nekojs.probe2.ir.type.JavaWildCardType;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Type;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TypeAdapterTest {

    static class Fixture<T extends Number> {
        List<String> list;
        T value;
        T[] array;
        List<? extends Number> wildcard;
    }

    private static final TypeAdapter ADAPTER = new TypeAdapter(List.of());

    private static Type typeOf(String field) {
        try {
            return Fixture.class.getDeclaredField(field).getGenericType();
        } catch (NoSuchFieldException exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    void mapsEveryReflectionShape() {
        assertInstanceOf(JavaClassType.class, ADAPTER.fromJava(String.class));
        assertInstanceOf(JavaParameterizedType.class, ADAPTER.fromJava(typeOf("list")));
        assertInstanceOf(JavaVariableType.class, ADAPTER.fromJava(typeOf("value")));
        assertInstanceOf(JavaWildCardType.class, ADAPTER.fromJava(typeArgument(typeOf("wildcard"))));
        assertInstanceOf(JavaArrayType.class, ADAPTER.fromJava(typeOf("array")));
        assertInstanceOf(JavaArrayType.class, ADAPTER.fromJava(String[].class));
    }

    /// A wildcard is a type argument, so it can only be reached through a parameterized field.
    private static Type typeArgument(Type parameterized) {
        return ((java.lang.reflect.ParameterizedType) parameterized).getActualTypeArguments()[0];
    }

    /// The built-in mapping must stay inside `JavaType`; only overrides are allowed to step outside
    /// the erasable subset in a future revision.
    @Test
    void builtInMappingAlwaysProducesAJavaType() {
        for (String field : List.of("list", "value", "array", "wildcard")) {
            assertInstanceOf(JavaType.class, ADAPTER.fromJava(typeOf(field)), field);
        }
    }

    @Test
    void parameterizedKeepsArgumentsAndDropsNothing() {
        JavaParameterizedType mapped = assertInstanceOf(JavaParameterizedType.class, ADAPTER.fromJava(typeOf("list")));
        assertEquals(List.class, mapped.base.erasedClass());
        assertEquals(1, mapped.params.size());
        assertNull(mapped.owner, "a top-level type has no owner");
    }

    @Test
    void unknownReflectionImplementationIsReportedWithItsCode() {
        Type unknown = new Type() {
        };
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> ADAPTER.fromJava(unknown));
        assertTrue(thrown.getMessage().contains("NEKO-4111"), thrown.getMessage());
    }

    @Test
    void nullPassesThroughFromJavaOrNull() {
        assertNull(ADAPTER.fromJavaOrNull(null));
    }

    @Test
    void arrayMappingKeepsOrder() {
        List<JavaType> mapped = ADAPTER.fromJava(new Type[]{ String.class, Integer.class });
        assertEquals(2, mapped.size());
        assertEquals(String.class, mapped.get(0).erasedClass());
        assertEquals(Integer.class, mapped.get(1).erasedClass());
    }

    /// A shape-scoped override is more specific than a free-standing one, so it wins.
    @Test
    void shapeScopedOverrideBeatsGenericOverride() {
        TypeAdapterOverride generic = new TypeAdapterOverride() {
            @Override
            public boolean test(Type type) {
                return true;
            }

            @Override
            public JavaType map(Type type) {
                return new JavaClassType(Number.class);
            }
        };
        TypeAdapterOverride scoped = new TypeAdapterOverride() {
            @Override
            public boolean test(Type type) {
                return type == String.class;
            }

            @Override
            public JavaType map(Type type) {
                return new JavaClassType(Long.class);
            }

            @Override
            public @Nullable TargetType target() {
                return TargetType.CLASS;
            }
        };

        TypeAdapter adapter = new TypeAdapter(List.of(generic, scoped));
        JavaClassType mapped = assertInstanceOf(JavaClassType.class, adapter.fromJava(String.class));
        assertEquals(Long.class, mapped.clazz);
        assertEquals(Number.class, adapter.fromJava(Integer.class).erasedClass(),
            "the scoped override must not claim types it does not test");
    }

    @Test
    void overrideReturningNullIsReportedWithItsCode() {
        TypeAdapterOverride broken = new TypeAdapterOverride() {
            @Override
            public boolean test(Type type) {
                return true;
            }

            @Override
            public JavaType map(Type type) {
                return null;
            }
        };

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
            () -> new TypeAdapter(List.of(broken)).fromJava(String.class));
        assertTrue(thrown.getMessage().contains("NEKO-4110"), thrown.getMessage());
    }
}
