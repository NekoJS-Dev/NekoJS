package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.transform.TypeAdapter;
import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.Type;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.WildType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.ParameterizedType;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/// Erasure is the one operation that makes [Type] meaningful: it is exactly "what this type
/// is once the generic arguments are gone". The table below is JLS 4.6 applied to each shape.
class TypeErasureTest {

    static class Fixture<T extends Number> {
        List<String> list;
        List<? super String> contravariant;
        List<? extends Number> covariant;
        Map.Entry<String, Integer> entry;
        T[] variableArray;
        T variable;
        String[] classArray;
        int[] primitiveArray;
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
    void classErasesToItself() {
        assertEquals(String.class, new ClassType(String.class).erasedClass());
    }

    @Test
    void parameterizedErasesToItsRawClass() {
        Type mapped = ADAPTER.fromJava(typeOf("list"));
        ParamType parameterized = assertInstanceOf(ParamType.class, mapped);
        assertEquals(List.class, parameterized.erasedClass());
    }

    @Test
    void nestedParameterizedErasesToItsRawClass() {
        assertEquals(Map.Entry.class, ADAPTER.fromJava(typeOf("entry")).erasedClass());
    }

    @Test
    void variableErasesToItsLeftmostBound() {
        VariableType variable = assertInstanceOf(VariableType.class, ADAPTER.fromJava(typeOf("variable")));
        assertEquals("T", variable.symbol);
        assertEquals(Number.class, variable.erasedClass());
    }

    @Test
    void arrayOfVariableErasesToArrayOfItsBound() {
        ArrayType array = assertInstanceOf(ArrayType.class, ADAPTER.fromJava(typeOf("variableArray")));
        assertEquals(Number[].class, array.erasedClass());
    }

    @Test
    void arrayClassKeepsItsErasedForm() {
        assertEquals(String[].class, ADAPTER.fromJava(typeOf("classArray")).erasedClass());
        assertEquals(int[].class, ADAPTER.fromJava(typeOf("primitiveArray")).erasedClass());
    }

    @Test
    void wildcardErasesToItsUpperBound() {
        ParameterizedType covariant = (ParameterizedType) typeOf("covariant");
        assertEquals(Number.class, ADAPTER.fromJava(covariant.getActualTypeArguments()[0]).erasedClass(),
            "? extends Number erases to Number");
    }

    /// The lower bound must not win: `List<? super String>` is not a relative of `List<String>`.
    @Test
    void contravariantWildcardErasesToObject() {
        ParameterizedType contravariant = (ParameterizedType) typeOf("contravariant");
        WildType wildcard = assertInstanceOf(WildType.class,
            ADAPTER.fromJava(contravariant.getActualTypeArguments()[0]));
        assertEquals(String.class, wildcard.lowerBounds.getFirst().erasedClass());
        assertEquals(Object.class, wildcard.erasedClass(), "? super String erases to Object");
    }

    @Test
    void unboundedWildcardErasesToObject() {
        WildType wildcard = new WildType(List.of(new ClassType(Object.class)), List.of());
        assertEquals(Object.class, wildcard.erasedClass());
    }

    /// `component` is a public mutable field, so the cached erasure must follow it.
    @Test
    void arrayErasureFollowsAReassignedComponent() {
        ArrayType array = new ArrayType(ADAPTER.fromJava(Number.class));
        assertEquals(Number[].class, array.erasedClass());
        array.component = ADAPTER.fromJava(String.class);
        assertEquals(String[].class, array.erasedClass());
    }
}
