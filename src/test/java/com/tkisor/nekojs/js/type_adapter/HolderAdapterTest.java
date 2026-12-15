//? if >=26 {
package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.data.ValueConversionException;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;
import graal.graalvm.polyglot.Context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks [HolderAdapter] rejection of invalid IDs and non-holder inputs.
/// Resolving a valid ID requires populated registries.
class HolderAdapterTest {

    private final HolderAdapter adapter = new HolderAdapter();

    @Test
    void invalidIdThrowsWithContext() {
        String message = assertThrows(ValueConversionException.class,
                () -> adapter.apply(Value.asValue("not an id!"))).getMessage();
        assertTrue(message.contains("Holder"), message);
        assertTrue(message.contains("invalid id"), message);
        assertTrue(message.contains("registry entry id"), message);
    }

    @Test
    void nonHolderValuesRejectedByTest() {
        try (var context = Context.newBuilder().build()) {
            assertEquals(false, adapter.test(context.asValue(new Object())));
            assertEquals(false, adapter.test(Value.asValue(42)));
            assertEquals(false, adapter.test(Value.asValue(true)));
        }
    }
}
//?}
