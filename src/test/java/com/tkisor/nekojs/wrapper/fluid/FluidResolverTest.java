//? if neoforge {
package com.tkisor.nekojs.wrapper.fluid;

import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.bindings.static_access.FluidJS;
import com.tkisor.nekojs.js.type_adapter.FluidIngredientAdapter;
import com.tkisor.nekojs.js.type_adapter.SizedFluidIngredientAdapter;
import com.tkisor.nekojs.testfixture.NativeLoadingServicesTestFixture;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import graal.graalvm.polyglot.Context;
import net.neoforged.neoforge.fluids.FluidStack;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("native-recipe-probe")
class FluidResolverTest {
    @BeforeAll
    static void bootstrap() {
        NativeLoadingServicesTestFixture.initialize();
        boolean metadata = VanillaRegistryProbe.registryMetadataAvailable();
        if (NativeLoadingServicesTestFixture.requiresIsolatedRegistryMetadata()) assertTrue(metadata);
        else Assumptions.assumeTrue(metadata, () -> "Native fluid registry unavailable: " + VanillaRegistryProbe.metadataFailure());
    }

    @Test
    void selectorsMatchAcrossSizedAndUnsizedEntryPoints() {
        var fluid = new FluidJS();
        for (String selector : List.of("*", "@minecraft", "/water/")) {
            var sized = fluid.sizedIngredient(selector);
            assertEquals(1000, sized.amount());
            assertTrue(sized.test(fluid.water()), selector);
            assertFalse(sized.ingredient().test(FluidStack.EMPTY), selector);
            assertTrue(fluid.sizedIngredient(selector, 120).test(fluid.water(120)));
            assertTrue(fluid.sizedIngredient("120x " + selector).test(fluid.water(120)));
        }
        assertThrows(ValueConversionException.class, () -> fluid.sizedIngredient("minecraft:empty"));
        assertThrows(ValueConversionException.class, () -> fluid.sizedIngredient("/^missing:/"));
        assertThrows(ValueConversionException.class, () -> fluid.of("2/0x minecraft:water"));
        try (var context = Context.newBuilder("js").build()) {
            assertTrue(new FluidIngredientAdapter().apply(context.eval("js", "({ingredient:'water'})")).test(fluid.water()));
            assertTrue(new SizedFluidIngredientAdapter().apply(context.eval("js", "({mod:'minecraft',amount:20})"))
                    .test(fluid.water(20)));
        }
    }

    @Test
    void multipleNativeAlternativesAndIntersectionsKeepTheirPredicates() {
        var fluid = new FluidJS();
        var union = fluid.ingredient("water", "lava").withAmount(20);
        assertTrue(union.test(fluid.water(20)));
        assertTrue(union.test(fluid.lava(20)));
        assertFalse(union.test(fluid.water(19)));
        try (var context = Context.newBuilder("js").build()) {
            var any = FluidResolver.sizedFromValue(context.eval("js", "({any:['water','lava'],amount:20})"));
            assertTrue(any.test(fluid.water(20)));
            assertTrue(any.test(fluid.lava(20)));
            var all = FluidResolver.sizedFromValue(context.eval("js", "({all:['water','water'],amount:20})"));
            assertTrue(all.test(fluid.water(20)));
            assertFalse(all.test(fluid.lava(20)));
            var not = FluidResolver.sizedFromValue(context.eval("js", "({not:'water',amount:20})"));
            assertFalse(not.test(fluid.water(20)));
            assertTrue(not.test(fluid.lava(20)));
            assertThrows(ValueConversionException.class, () -> FluidResolver.ingredientFromValue(
                    context.eval("js", "({all:['water','lava']})")));
        }
    }
}
//?}
