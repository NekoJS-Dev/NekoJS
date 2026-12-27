// Fabric has no equivalent implementation yet; drop this whole-file guard once the port is done.
//? if neoforge {
//? if >=26 {
package com.tkisor.nekojs.api.recipe;

import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests ingredient matching and transformations when vanilla registries are available.
class IngredientActionRegistryTest {

    @BeforeAll
    static void requireVanillaRegistries() {
        Assumptions.assumeTrue(
                VanillaRegistryProbe.available(),
                "item stack components need vanilla registries (no FML loader in bare JUnit)");
    }

    private final Identifier recipeId = Identifier.fromNamespaceAndPath("nekojs", "test_recipe");

    @AfterEach
    void tearDown() {
        IngredientActionRegistry.remove(recipeId);
    }

    private static CraftingInput inputOf(ItemStack... stacks) {
        return CraftingInput.of(1, stacks.length, List.of(stacks));
    }

    private ItemStack damageRemainder(int damage) {
        ItemStack tool = new ItemStack(Items.IRON_PICKAXE);
        tool.setDamageValue(damage);
        assertTrue(tool.isDamageableItem());
        assertEquals(damage, tool.getDamageValue());
        CraftingInput input = inputOf(tool);
        NonNullList<ItemStack> remainders = CraftingRecipe.defaultCraftingReminder(input);
        assertSame(remainders, IngredientActionRegistry.transform(recipeId, input, remainders));
        assertEquals(damage, input.getItem(0).getDamageValue(), "The input tool must not be changed");
        return remainders.get(0);
    }

    @Test
    void damageActionWearsItemAndConsumesAtBreakPoint() {
        Item tool = Items.IRON_PICKAXE;
        IngredientActionRegistry.record(recipeId, new IngredientActionRegistry.Action(
                IngredientActionRegistry.Kind.DAMAGE, Ingredient.of(tool), 10, ItemStack.EMPTY));

        int max = new ItemStack(tool).getMaxDamage();
        assertTrue(max > 11, "The fixture needs more than one craft of durability");
        ItemStack worn = damageRemainder(0);
        assertEquals(tool, worn.getItem());
        assertEquals(10, worn.getDamageValue(), "The matched tool must take exactly ten damage");
        assertEquals(max - 1, damageRemainder(max - 11).getDamageValue(), "One point of durability must survive");
        assertTrue(damageRemainder(max - 10).isEmpty(), "Damage at max durability must consume the item");
        assertTrue(damageRemainder(max - 5).isEmpty(), "Damage past max durability must consume the item");
    }

    @Test
    void damageActionCannotOverflowAndRepairAWornTool() {
        IngredientActionRegistry.record(recipeId, new IngredientActionRegistry.Action(
                IngredientActionRegistry.Kind.DAMAGE, Ingredient.of(Items.IRON_PICKAXE), Integer.MAX_VALUE, ItemStack.EMPTY));

        assertTrue(damageRemainder(1).isEmpty(), "Excess damage must consume the tool even if the sum exceeds int range");
    }

    @Test
    void unbreakableMatchedItemIsKeptIntactByDamageAction() {
        Item plain = Items.STONE;
        IngredientActionRegistry.record(recipeId, new IngredientActionRegistry.Action(
                IngredientActionRegistry.Kind.DAMAGE, Ingredient.of(plain), 5, ItemStack.EMPTY));

        ItemStack plainStack = new ItemStack(plain);
        assertFalse(plainStack.isDamageableItem());
        CraftingInput input = inputOf(plainStack);
        NonNullList<ItemStack> remainders = CraftingRecipe.defaultCraftingReminder(input);
        IngredientActionRegistry.transform(recipeId, input, remainders);
        assertNotSame(plainStack, remainders.get(0));

        assertEquals(plain, remainders.get(0).getItem(), "unbreakable item under a damage action must be kept");
        assertEquals(0, remainders.get(0).getDamageValue());
    }

    @Test
    void keepActionReturnsFreshCopyAndUnmatchedSlotsKeepVanillaRemainder() {
        // A water bucket leaves an empty bucket even when no action matches its slot.
        IngredientActionRegistry.record(recipeId, new IngredientActionRegistry.Action(
                IngredientActionRegistry.Kind.KEEP, Ingredient.of(Items.DIAMOND), 1, ItemStack.EMPTY));

        ItemStack diamond = new ItemStack(Items.DIAMOND, 3);
        ItemStack waterBucket = new ItemStack(Items.WATER_BUCKET);
        CraftingInput input = inputOf(diamond, waterBucket);
        NonNullList<ItemStack> remainders = CraftingRecipe.defaultCraftingReminder(input);
        IngredientActionRegistry.transform(recipeId, input, remainders);

        assertEquals(Items.DIAMOND, remainders.get(0).getItem(), "keep action must keep the matched ingredient");
        assertFalse(remainders.get(0).isEmpty());
        assertEquals(1, remainders.get(0).getCount(), "Kept copy must be a single item");
        assertNotSame(input.getItem(0), remainders.get(0));
        assertEquals(3, input.getItem(0).getCount(), "The input stack must not be consumed by the transformation");
        assertEquals(Items.BUCKET, remainders.get(1).getItem(), "unmatched slot must keep vanilla crafting remainder");
    }

    @Test
    void unmatchedPlainSlotStaysEmpty() {
        Item target = Items.STONE;
        Item other = Items.STICK;
        IngredientActionRegistry.record(recipeId, new IngredientActionRegistry.Action(
                IngredientActionRegistry.Kind.KEEP, Ingredient.of(target), 1, ItemStack.EMPTY));

        CraftingInput input = inputOf(new ItemStack(target), new ItemStack(other));
        NonNullList<ItemStack> remainders = CraftingRecipe.defaultCraftingReminder(input);
        IngredientActionRegistry.transform(recipeId, input, remainders);

        assertEquals(target, remainders.get(0).getItem(), "matched slot must be kept");
        assertTrue(remainders.get(1).isEmpty(), "unmatched plain item has no remainder and no action match");
    }

    @Test
    void replaceActionSwapsMatchedSlotOnly() {
        Item target = Items.STONE;
        Item replacement = Items.PAPER;
        Item bystander = Items.DIRT;
        ItemStack template = new ItemStack(replacement, 2);
        IngredientActionRegistry.record(recipeId, new IngredientActionRegistry.Action(
                IngredientActionRegistry.Kind.REPLACE, Ingredient.of(target), 1, template));

        CraftingInput input = inputOf(new ItemStack(target), new ItemStack(bystander));
        NonNullList<ItemStack> remainders = CraftingRecipe.defaultCraftingReminder(input);
        IngredientActionRegistry.transform(recipeId, input, remainders);

        assertNotSame(template, remainders.get(0), "A craft must not expose the shared replacement template");
        assertEquals(replacement, remainders.get(0).getItem(), "matched slot must be replaced");
        assertEquals(2, remainders.get(0).getCount(), "replacement must carry its own count");
        assertTrue(remainders.get(1).isEmpty(), "unmatched bystander stays empty");
    }

    @Test
    void clearDropsAllActionsForNextScriptRun() {
        assertTrue(IngredientActionRegistry.isEmpty(), "The clear test must not discard unrelated actions");
        Item target = Items.STONE;
        IngredientActionRegistry.record(recipeId, new IngredientActionRegistry.Action(
                IngredientActionRegistry.Kind.KEEP, Ingredient.of(target), 1, ItemStack.EMPTY));
        CraftingInput input = inputOf(new ItemStack(target));
        NonNullList<ItemStack> before = CraftingRecipe.defaultCraftingReminder(input);
        IngredientActionRegistry.transform(recipeId, input, before);
        assertEquals(target, before.get(0).getItem(), "The action must apply before clear()");

        IngredientActionRegistry.clear();
        assertTrue(IngredientActionRegistry.isEmpty());
        NonNullList<ItemStack> remainders = CraftingRecipe.defaultCraftingReminder(input);
        IngredientActionRegistry.transform(recipeId, input, remainders);
        assertTrue(remainders.get(0).isEmpty(), "after clear() no action may apply");
    }
}
//?}
//?}
