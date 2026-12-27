//? if neoforge {
package com.tkisor.nekojs.wrapper.item;

import com.tkisor.nekojs.bindings.static_access.IngredientFactory;
import com.tkisor.nekojs.testfixture.NativeLoadingServicesTestFixture;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
//? if >=26 {
import com.tkisor.nekojs.platform.compat.ExactStackIngredient;
//?} else {
/*import net.neoforged.neoforge.common.crafting.DataComponentIngredient;
*///?}
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@Tag("native-recipe-probe")
class IngredientAlternativesTest {
    @Test
    void addingPaperKeepsTheSwordComponentRequirement() {
        NativeLoadingServicesTestFixture.initialize();
        boolean metadata = VanillaRegistryProbe.registryMetadataAvailable();
        if (NativeLoadingServicesTestFixture.requiresIsolatedRegistryMetadata()) assertTrue(metadata);
        else Assumptions.assumeTrue(metadata, () -> "Native item registry unavailable: " + VanillaRegistryProbe.metadataFailure());

        var ordinary = new ItemStack(Items.IRON_SWORD);
        var sword = ordinary.copy();
        sword.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        //? if >=26 {
        Ingredient exact = ExactStackIngredient.of(sword);
        //?} else {
        /*Ingredient exact = DataComponentIngredient.of(true, sword);
        *///?}
        var paper = new ItemStack(Items.PAPER);
        var factory = new IngredientFactory();
        var union = factory.any(exact);
        assertFalse(union.test(ordinary));
        assertTrue(union.test(sword));
        assertFalse(union.test(paper));
        union.or("minecraft:paper");
        for (var combined : new IngredientJS[]{union, factory.any(exact, Ingredient.of(Items.PAPER))}) {
            assertFalse(combined.test(ordinary));
            assertTrue(combined.test(sword));
            assertTrue(combined.test(paper));
            assertFalse(combined.test(new ItemStack(Items.STONE)));
        }
    }
}
//?}
