package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.impl.IrDump;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapter;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapterOverride;
import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.RawType;
import com.tkisor.nekojs.probe2.ir.type.Type;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.WildType;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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

    private static java.lang.reflect.Type typeOf(String field) {
        try {
            return Fixture.class.getDeclaredField(field).getGenericType();
        } catch (NoSuchFieldException exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    void mapsEveryReflectionShape() {
        assertInstanceOf(ClassType.class, ADAPTER.fromJava(String.class));
        assertInstanceOf(ParamType.class, ADAPTER.fromJava(typeOf("list")));
        assertInstanceOf(VariableType.class, ADAPTER.fromJava(typeOf("value")));
        assertInstanceOf(WildType.class, ADAPTER.fromJava(typeArgument(typeOf("wildcard"))));
        assertInstanceOf(ArrayType.class, ADAPTER.fromJava(typeOf("array")));
        assertInstanceOf(ArrayType.class, ADAPTER.fromJava(String[].class));
    }

    /// A wildcard is a type argument, so it can only be reached through a parameterized field.
    private static java.lang.reflect.Type typeArgument(java.lang.reflect.Type parameterized) {
        return ((java.lang.reflect.ParameterizedType) parameterized).getActualTypeArguments()[0];
    }

    /// The built-in mapping produces exactly the five reflected kinds; nothing wider sneaks in.
    @Test
    void builtInMappingProducesTheReflectedKinds() {
        assertEquals(ClassType.class, ADAPTER.fromJava(String.class).getClass());
        assertEquals(ParamType.class, ADAPTER.fromJava(typeOf("list")).getClass());
        assertEquals(VariableType.class, ADAPTER.fromJava(typeOf("value")).getClass());
        assertEquals(WildType.class, ADAPTER.fromJava(typeArgument(typeOf("wildcard"))).getClass());
        assertEquals(ArrayType.class, ADAPTER.fromJava(typeOf("array")).getClass());
    }

    /// Any node may sit inside a container now, and erasure reports the absence instead of guessing.
    @Test
    void aContainerMayHoldATypeWithNoJavaClass() {
        ArrayType array = new ArrayType(new RawType("$Foo"));
        assertNull(array.erasedClass(), "there is no Java class for $Foo[]");

        ParamType applied = new ParamType(
            new ClassType(List.class),
            List.of(new OrType(List.of(new ClassType(String.class), new RawType("$Bar")))),
            null);
        assertEquals(List.class, applied.erasedClass(),
            "arguments never change which class a parameterized type is");
    }

    @Test
    void parameterizedKeepsArgumentsAndDropsNothing() {
        ParamType mapped = assertInstanceOf(ParamType.class, ADAPTER.fromJava(typeOf("list")));
        assertEquals(List.class, mapped.base.erasedClass());
        assertEquals(1, mapped.params.size());
        assertNull(mapped.owner, "a top-level type has no owner");
    }

    @Test
    void unknownReflectionImplementationIsReportedWithItsCode() {
        java.lang.reflect.Type unknown = new java.lang.reflect.Type() {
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
        List<Type> mapped = ADAPTER.fromJava(new java.lang.reflect.Type[]{ String.class, Integer.class });
        assertEquals(2, mapped.size());
        assertEquals(String.class, mapped.get(0).erasedClass());
        assertEquals(Integer.class, mapped.get(1).erasedClass());
    }

    /// A shape-scoped override is more specific than a free-standing one, so it wins.
    @Test
    void shapeScopedOverrideBeatsGenericOverride() {
        TypeAdapterOverride generic = new TypeAdapterOverride() {
            @Override
            public boolean test(java.lang.reflect.Type type) {
                return true;
            }

            @Override
            public Type map(java.lang.reflect.Type type) {
                return new ClassType(Number.class);
            }
        };
        TypeAdapterOverride scoped = new TypeAdapterOverride() {
            @Override
            public boolean test(java.lang.reflect.Type type) {
                return type == String.class;
            }

            @Override
            public Type map(java.lang.reflect.Type type) {
                return new ClassType(Long.class);
            }

            @Override
            public @Nullable TargetType target() {
                return TargetType.CLASS;
            }
        };

        TypeAdapter adapter = new TypeAdapter(List.of(generic, scoped));
        ClassType mapped = assertInstanceOf(ClassType.class, adapter.fromJava(String.class));
        assertEquals(Long.class, mapped.clazz);
        assertEquals(Number.class, adapter.fromJava(Integer.class).erasedClass(),
            "the scoped override must not claim types it does not test");
    }

    @Test
    void overrideReturningNullIsReportedWithItsCode() {
        TypeAdapterOverride broken = new TypeAdapterOverride() {
            @Override
            public boolean test(java.lang.reflect.Type type) {
                return true;
            }

            @Override
            public Type map(java.lang.reflect.Type type) {
                return null;
            }
        };

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
            () -> new TypeAdapter(List.of(broken)).fromJava(String.class));
        assertTrue(thrown.getMessage().contains("NEKO-4110"), thrown.getMessage());
    }

    // ------------------------------------------------------------------ self-referential bounds

    /// `T extends Comparable<T>` — the shape that made eager bound expansion recurse forever.
    static class SelfBounded<T extends Comparable<T>> {
        T value;
    }

    private static java.lang.reflect.Type selfBoundedType() {
        try {
            return SelfBounded.class.getDeclaredField("value").getGenericType();
        } catch (NoSuchFieldException exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    void aSelfReferentialBoundBecomesACycleInsteadOfRecursing() {
        VariableType variable = assertInstanceOf(VariableType.class, ADAPTER.fromJava(selfBoundedType()));

        assertEquals("T", variable.symbol);
        assertEquals(1, variable.bounds.size(), "T extends Comparable<T> has one bound");
        ParamType bound = assertInstanceOf(ParamType.class, variable.bounds.getFirst());
        assertEquals(Comparable.class, bound.base.erasedClass());
        assertSame(variable, bound.params.getFirst(), "the bound points back at the variable it bounds");
        assertEquals(Comparable.class, variable.erasedClass());
    }

    @Test
    void oneAdapterMapsAVariableToTheSameNodeTwice() {
        assertSame(ADAPTER.fromJava(selfBoundedType()), ADAPTER.fromJava(selfBoundedType()),
            "without the cache the second mapping would expand the bound again");
    }

    @Test
    void printingACyclicVariableTerminates() {
        assertEquals("T extends java:java.lang.Comparable<T>",
            IrDump.printType(ADAPTER.fromJava(selfBoundedType())));
    }

    @Test
    void comparingACyclicVariableTerminates() {
        VariableType variable = assertInstanceOf(VariableType.class, ADAPTER.fromJava(selfBoundedType()));

        assertEquals(variable, variable, "equality must not walk the bounds of a cyclic variable");
        assertEquals(variable.hashCode(), variable.hashCode(), "neither may hashing");
    }
}
