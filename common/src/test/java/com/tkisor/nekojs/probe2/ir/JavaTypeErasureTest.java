package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.transform.TypeAdapter;
import com.tkisor.nekojs.probe2.ir.type.JavaArrayType;
import com.tkisor.nekojs.probe2.ir.type.JavaClassType;
import com.tkisor.nekojs.probe2.ir.type.JavaParameterizedType;
import com.tkisor.nekojs.probe2.ir.type.JavaType;
import com.tkisor.nekojs.probe2.ir.type.JavaVariableType;
import com.tkisor.nekojs.probe2.ir.type.JavaWildCardType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/// Erasure is the one operation that makes [JavaType] meaningful: it is exactly "what this type
/// is once the generic arguments are gone". The table below is JLS 4.6 applied to each shape.
class JavaTypeErasureTest {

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

    private static Type typeOf(String field) {
        try {
            return Fixture.class.getDeclaredField(field).getGenericType();
        } catch (NoSuchFieldException exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    void classErasesToItself() {
        assertEquals(String.class, new JavaClassType(String.class).erasedClass());
    }

    @Test
    void parameterizedErasesToItsRawClass() {
        JavaType mapped = ADAPTER.fromJava(typeOf("list"));
        JavaParameterizedType parameterized = assertInstanceOf(JavaParameterizedType.class, mapped);
        assertEquals(List.class, parameterized.erasedClass());
    }

    @Test
    void nestedParameterizedErasesToItsRawClass() {
        assertEquals(Map.Entry.class, ADAPTER.fromJava(typeOf("entry")).erasedClass());
    }

    @Test
    void variableErasesToItsLeftmostBound() {
        JavaVariableType variable = assertInstanceOf(JavaVariableType.class, ADAPTER.fromJava(typeOf("variable")));
        assertEquals("T", variable.symbol);
        assertEquals(Number.class, variable.erasedClass());
    }

    @Test
    void arrayOfVariableErasesToArrayOfItsBound() {
        JavaArrayType array = assertInstanceOf(JavaArrayType.class, ADAPTER.fromJava(typeOf("variableArray")));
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
        JavaWildCardType wildcard = assertInstanceOf(JavaWildCardType.class,
            ADAPTER.fromJava(contravariant.getActualTypeArguments()[0]));
        assertEquals(String.class, wildcard.lowerBounds.getFirst().erasedClass());
        assertEquals(Object.class, wildcard.erasedClass(), "? super String erases to Object");
    }

    @Test
    void unboundedWildcardErasesToObject() {
        JavaWildCardType wildcard = new JavaWildCardType(List.of(new JavaClassType(Object.class)), List.of());
        assertEquals(Object.class, wildcard.erasedClass());
    }

    /// `component` is a public mutable field, so the cached erasure must follow it.
    @Test
    void arrayErasureFollowsAReassignedComponent() {
        JavaArrayType array = new JavaArrayType(ADAPTER.fromJava(Number.class));
        assertEquals(Number[].class, array.erasedClass());
        array.component = ADAPTER.fromJava(String.class);
        assertEquals(String[].class, array.erasedClass());
    }
}
