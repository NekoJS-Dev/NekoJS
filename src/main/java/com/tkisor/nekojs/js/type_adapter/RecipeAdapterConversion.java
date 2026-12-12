package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.data.ValueConversionException;
import graal.graalvm.polyglot.Value;

import java.util.function.Function;

final class RecipeAdapterConversion {
    private RecipeAdapterConversion() {}

    static <T> T convert(Class<T> target, String expectedShape, Value value, Function<Value, T> resolver) {
        try {
            return resolver.apply(value);
        } catch (ValueConversionException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ValueConversionException(target, expectedShape, value, e.getMessage(), e);
        }
    }
}
