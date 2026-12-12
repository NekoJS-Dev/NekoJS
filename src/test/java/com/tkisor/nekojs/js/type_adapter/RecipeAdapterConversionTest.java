package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.data.ValueConversionException;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RecipeAdapterConversionTest {
    @Test
    void preservesNestedConversionFailure() {
        var original = new ValueConversionException(Integer.class, "positive integer count", 0, "Invalid count");
        var thrown = assertThrows(ValueConversionException.class, () ->
                RecipeAdapterConversion.convert(String.class, "ingredient", Value.asValue("stone"), value -> {
                    throw original;
                }));
        assertSame(original, thrown);
    }

    @Test
    void wrapsResolverFailureWithOriginalInputAndCause() {
        Value input = Value.asValue("invalid");
        var cause = new IllegalArgumentException("Unknown id");
        var thrown = assertThrows(ValueConversionException.class, () ->
                RecipeAdapterConversion.convert(String.class, "item id", input, value -> {
                    assertSame(input, value);
                    throw cause;
                }));
        assertSame(String.class, thrown.targetClass());
        assertEquals("item id", thrown.expectedShape());
        assertEquals("[NekoJS] Cannot convert Value to java.lang.String (expected item id): Unknown id", thrown.getMessage());
        assertSame(cause, thrown.getCause());
    }
}
