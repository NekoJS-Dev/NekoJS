package com.tkisor.nekojs.platform.compat;

//? if >=26 {
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Ingredient;
//?}
//? if fabric {
/*import net.minecraft.world.item.crafting.display.SlotDisplay;
*///?}
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.level.Level;

public final class McRecipeCompat {
    private McRecipeCompat() {}

//? if >=26 {
    public static boolean requiresStackTest(Ingredient ingredient) {
//? if fabric {
/*        return ingredient.requiresTesting();
*///?} else {
        return !ingredient.isSimple();
//?}
    }

    /// Checks the ingredient's real candidates. Fabric intersections can omit an item when
    /// only a non-default component variant satisfies all children.
    public static boolean anyInputItem(Ingredient ingredient, Predicate<Holder<Item>> matches) {
        if (ingredient.items().anyMatch(matches)) return true;
//? if fabric {
/*        return ingredient.requiresTesting() && matchesVariant(ingredient.display(), stack ->
                matches.test(stack.typeHolder()) && ingredient.test(stack));
*///?} else {
        return false;
//?}
    }
//?}

//? if fabric {
/*    // Displays supply candidate stacks only. Always test them against the whole ingredient.
    private static boolean matchesVariant(SlotDisplay display, Predicate<ItemStack> matches) {
        return switch (display) {
            case SlotDisplay.ItemStackSlotDisplay stack -> matches.test(stack.stack().create());
            case SlotDisplay.Composite group -> group.contents().stream().anyMatch(child -> matchesVariant(child, matches));
            case SlotDisplay.WithRemainder remainder -> matchesVariant(remainder.input(), matches);
            default -> false;
        };
    }

*///?}
    public static ItemStack assemble(CraftingRecipe recipe, CraftingInput input, Level level) {
//? if >=26 {
        return recipe.assemble(input);
//?} else {
        /*return recipe.assemble(input, level.registryAccess());
*///?}
    }
}
