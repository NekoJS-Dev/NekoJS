//? if neoforge {
package com.tkisor.nekojs.wrapper.fluid;

import com.tkisor.nekojs.api.data.ValueConversionException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FluidInputTest {
    @Test
    void amountsAreValidatedBeforeNarrowingToAnInteger() {
        for (String amount : List.of("2/0", "0/0", "1b/0", "3e12", "2147483648", "1e500", "-1/-2", "0", "1/2")) {
            var failure = assertThrows(ValueConversionException.class,
                    () -> FluidInput.parse(amount + "x minecraft:water"), amount);
            assertTrue(failure.getMessage().contains("NEKO-5012"), amount);
        }
        assertEquals(Integer.MAX_VALUE, FluidInput.parse("2147483647x minecraft:water").amount());
        assertEquals(2, FluidInput.parse("2x water").amount());
        assertEquals(500, FluidInput.parse("1b/2x water").amount());
        assertEquals(333, FluidInput.parse("1B/3x water").amount());
    }

    @Test
    void selectorsSurviveBothDefaultAndExplicitAmounts() {
        for (String selector : List.of("water", "#minecraft:water", "*", "@minecraft", "/water/", "/x y/")) {
            assertEquals(new FluidInput(selector, 1000), FluidInput.parse(selector));
            assertEquals(new FluidInput(selector, 120), FluidInput.parse("120x " + selector));
        }
    }
}
//?}
