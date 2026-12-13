package com.tkisor.nekojs.bindings.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.testfixture.NativeLoadingServicesTestFixture;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@Tag("native-recipe-probe")
class MinecraftRecipeHandlerTest {
    @Test
    void inlineShapedEncodesEachOccupiedCellOnceAndReusesKeys() {
        NativeLoadingServicesTestFixture.initialize();
        Assumptions.assumeTrue(VanillaRegistryProbe.available(), "Vanilla item components are required");
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var event = new RecipeEventJS(Map.of(), registries) {
            int encodings;

            @Override
            public JsonElement serializeIngredient(Ingredient ingredient) {
                encodings++;
                return super.serializeIngredient(ingredient);
            }
        };
        var stone = Ingredient.of(Items.STONE);
        var rows = List.of(Arrays.asList(stone, null, Ingredient.of(Items.STONE)),
                List.of(Ingredient.of(), Ingredient.of(Items.DIRT), stone));
        var recipe = new MinecraftRecipeHandler(event)
                .crafting_shaped(new ItemStack(Items.STICK), rows, Optional.of("test")).json();

        assertEquals(4, event.encodings);
        assertEquals(JsonParser.parseString("[\"A A\",\" BA\"]"), recipe.get("pattern"));
        assertEquals("test", recipe.get("group").getAsString());
        var keys = recipe.getAsJsonObject("key");
        assertEquals(List.of("A", "B"), List.copyOf(keys.keySet()));
        var ops = registries.createSerializationContext(JsonOps.INSTANCE);
        assertTrue(Ingredient.CODEC.parse(ops, keys.get("A")).getOrThrow().test(new ItemStack(Items.STONE)));
        assertTrue(Ingredient.CODEC.parse(ops, keys.get("B")).getOrThrow().test(new ItemStack(Items.DIRT)));
        assertNotNull(Recipe.CODEC.parse(ops, recipe).getOrThrow());
    }
}
