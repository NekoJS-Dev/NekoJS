package com.tkisor.nekojs.wrapper.item;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.wrapper.NekoWrapper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
//? if neoforge {
import net.neoforged.neoforge.common.crafting.DifferenceIngredient;
import net.neoforged.neoforge.common.crafting.IntersectionIngredient;
//?}
import java.util.ArrayList;
import java.util.List;

public class IngredientJS implements NekoWrapper<Ingredient> {
    private final List<Ingredient> alternatives = new ArrayList<>();
    private Ingredient cached;

    public IngredientJS() {}

    public IngredientJS(String... ids) {
        // Inline instead of delegating to or(): calling an instance method from a
        // constructor can hand a partially initialized `this` out (this-escape).
        for (String id : ids) {
            this.alternatives.add(IngredientResolver.fromString(id));
        }
    }

    public IngredientJS(Ingredient ingredient) {
        // Inline instead of delegating to or(): calling an instance method from a
        // constructor can hand a partially initialized `this` out (this-escape).
        Ingredient resolved = IngredientResolver.fromIngredient(ingredient);
        if (resolved != null && !resolved.isEmpty()) this.alternatives.add(resolved);
    }

    public IngredientJS or(String id) {
        this.alternatives.add(IngredientResolver.fromString(id));
        this.cached = null;
        return this;
    }

    public IngredientJS or(NekoId id) {
        this.alternatives.add(IngredientResolver.fromNekoId(id));
        this.cached = null;
        return this;
    }

    public IngredientJS or(Item item) {
        this.alternatives.add(IngredientResolver.fromItem(item));
        this.cached = null;
        return this;
    }

    public IngredientJS or(ItemStack stack) {
        return or(IngredientResolver.fromStack(stack));
    }

    public IngredientJS or(Ingredient ingredient) {
        Ingredient resolved = IngredientResolver.fromIngredient(ingredient);
        if (resolved != null && !resolved.isEmpty()) {
            this.alternatives.add(resolved);
            this.cached = null;
        }
        return this;
    }

    public IngredientJS or(IngredientJS other) {
        return or(other.unwrap());
    }

//? if neoforge {
    public IngredientJS and(Ingredient ingredient) {
        return new IngredientJS(IntersectionIngredient.of(unwrap(), ingredient));
    }

    public IngredientJS intersect(Ingredient ingredient) {
        return and(ingredient);
    }

    public IngredientJS except(Ingredient ingredient) {
        return new IngredientJS(DifferenceIngredient.of(unwrap(), ingredient));
    }

    public IngredientJS subtract(Ingredient ingredient) {
        return except(ingredient);
    }
//?}

    public IngredientJS asIngredient() {
        return this;
    }

//? if neoforge {
    public SizedIngredientJS asStack() {
        return withCount(1);
    }

    public SizedIngredientJS withCount(int count) {
        return new SizedIngredientJS(unwrap(), count);
    }
//?}

    public boolean matches(ItemStack stack) {
        return unwrap().test(stack);
    }

    public boolean test(ItemStack stack) {
        return matches(stack);
    }

    public boolean matches(Ingredient ingredient) {
        for (ItemStack stack : stacks()) {
            if (ingredient.test(stack)) return true;
        }
        return false;
    }

    public ItemStack first() {
        List<ItemStack> stacks = stacks();
        return stacks.isEmpty() ? ItemStack.EMPTY : stacks.getFirst();
    }

    public List<ItemStack> stacks() {
        // items() has no equivalent non-deprecated API (getValues().stream() does not expand custom ingredients), so it is kept on purpose
//? if >=26 {
        @SuppressWarnings("deprecation")
        List<ItemStack> result = unwrap().items().map(ItemStack::new).toList();
        return result;
//?} else {
        /*return List.of(unwrap().getItems());
*///?}
    }

    public List<ItemStack> displayStacks() {
        return stacks();
    }

    public boolean isEmpty() {
        return this.alternatives.isEmpty();
    }

//? if <26 {
    /*public ItemStack[] getItems() {
        return unwrap().getItems();
    }
*///?}
    @Override
    public Ingredient unwrap() {
        if (cached == null) {
            cached = IngredientResolver.combine(alternatives);
        }
        return cached;
    }
}

