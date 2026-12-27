//? if >=26 {
package com.tkisor.nekojs.api.recipe;

import net.minecraft.core.NonNullList;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/// Stores crafting remainder actions by recipe ID in memory, not in recipe JSON.
/// Recipe scripts populate a draft; crafting uses the published table until the
/// next draft is published. Slots without a matching action keep their vanilla remainder.
public final class IngredientActionRegistry {

    /** The kind of an action. */
    public enum Kind {
        /// Applies `amount` damage (minimum one). Keeps non-damageable items and
        /// consumes items that run out of durability.
        DAMAGE,
        /** Keeps the ingredient as it is, using a copy that loses no durability. */
        KEEP,
        /** Replaces the ingredient with the given item. */
        REPLACE
    }

    /**
     * One action: {@code filter} matches ingredient stacks in the crafting grid
     * ({@link Ingredient#test(ItemStack)}), {@code amount} is used by DAMAGE only, and
     * {@code replacement} is used by REPLACE only.
     */
    public record Action(Kind kind, Ingredient filter, int amount, ItemStack replacement) {}

    private static volatile Map<Identifier, List<Action>> actions = new ConcurrentHashMap<>();
    private static final ThreadLocal<Map<Identifier, List<Action>>> DRAFT = new ThreadLocal<>();

    private static Map<Identifier, List<Action>> writableActions() {
        var draft = DRAFT.get();
        return draft == null ? actions : draft;
    }

    public static <T> T withDraft(Map<Identifier, List<Action>> draft, Supplier<T> operation) {
        var previous = DRAFT.get();
        DRAFT.set(draft);
        try {
            return operation.get();
        } finally {
            if (previous == null) {
                DRAFT.remove();
            } else {
                DRAFT.set(previous);
            }
        }
    }

    public static void publishDraft(Map<Identifier, List<Action>> draft) {
        actions = new ConcurrentHashMap<>(draft);
    }

    private IngredientActionRegistry() {}

    /// Clears the current thread's draft, or the published table if no draft is active.
    public static void clear() {
        writableActions().clear();
    }

    public static boolean isEmpty() {
        return actions.isEmpty();
    }

    public static void record(Identifier recipeId, Action action) {
        if (recipeId == null || action == null) return;
        writableActions().computeIfAbsent(recipeId, k -> new ArrayList<>()).add(action);
    }

    /// Discards the removed recipe's actions even when a new recipe later reuses its ID.
    public static void remove(Identifier recipeId) {
        if (recipeId != null) writableActions().remove(recipeId);
    }

    /** Re-keys any actions recorded under {@code oldId} to {@code newId}. */
    public static void rekey(Identifier oldId, Identifier newId) {
        if (oldId == null || newId == null || oldId.equals(newId)) return;
        var current = writableActions();
        List<Action> moved = current.remove(oldId);
        if (moved != null && !moved.isEmpty()) {
            current.computeIfAbsent(newId, k -> new ArrayList<>()).addAll(moved);
        }
    }

    /**
     * Rewrites the default remainder table for one recipe id. For each grid slot that matches an
     * action filter, it replaces the remainder of that slot; other slots stay untouched. Only the
     * first matching action applies to a slot, in script declaration order.
     *
     * @return the passed-in {@code remainders}, modified in place; when nothing matches, the content
     *         equals the vanilla result
     */
    public static NonNullList<ItemStack> transform(Identifier recipeId, CraftingInput input, NonNullList<ItemStack> remainders) {
        List<Action> actions = recipeId == null ? null : IngredientActionRegistry.actions.get(recipeId);
        if (actions == null || actions.isEmpty() || input == null) {
            return remainders;
        }
        for (int slot = 0; slot < remainders.size() && slot < input.size(); slot++) {
            ItemStack gridStack = input.getItem(slot);
            if (gridStack.isEmpty()) continue;
            for (Action action : actions) {
                if (!action.filter().test(gridStack)) continue;
                remainders.set(slot, apply(action, gridStack));
                break;
            }
        }
        return remainders;
    }

    private static ItemStack apply(Action action, ItemStack gridStack) {
        return switch (action.kind()) {
            case KEEP -> gridStack.copyWithCount(1);
            case REPLACE -> action.replacement().copy();
            case DAMAGE -> {
                ItemStack copy = gridStack.copyWithCount(1);
                if (!copy.isDamageableItem()) {
                    yield copy;
                }
                long newDamage = (long) copy.getDamageValue() + Math.max(1, action.amount());
                if (newDamage >= copy.getMaxDamage()) {
                    yield ItemStack.EMPTY;
                }
                copy.setDamageValue((int) newDamage);
                yield copy;
            }
        };
    }
}
//?}
