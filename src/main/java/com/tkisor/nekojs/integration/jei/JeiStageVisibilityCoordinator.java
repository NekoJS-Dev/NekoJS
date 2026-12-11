package com.tkisor.nekojs.integration.jei;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.stage.MinecraftStageRegistryAccess;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.IRecipeLookup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Loader-neutral coordinator synchronizing dynamic stage-gated item and recipe visibility in JEI
/// against [ClientStageMirror#SHARED].
public final class JeiStageVisibilityCoordinator {

    private final Object lock = new Object();
    private volatile @Nullable IJeiRuntime activeRuntime;

    /// Tracks [ItemStack] ingredients hidden specifically by stage gates during the active
    /// [IJeiRuntime] session, kept separate from static script removals.
    private final Map<NekoId, List<ItemStack>> hiddenItems = new LinkedHashMap<>();

    /// Tracks recipe instances hidden specifically by stage gates during the active
    /// [IJeiRuntime] session, keyed by JEI recipe type and [NekoId].
    private final Map<Object, Map<NekoId, List<Object>>> hiddenRecipes = new LinkedHashMap<>();

    /// Retains categories with stage-hidden recipes so empty categories can still be unhidden.
    private final Map<Object, IRecipeCategory<?>> hiddenCategories = new LinkedHashMap<>();

    /// Tracks the set of recipe IDs already evaluated against JEI in the active runtime session.
    private final Set<NekoId> syncedHiddenRecipeIds = new HashSet<>();

    /// Records item IDs statically removed by script events in this session.
    private final Set<NekoId> staticallyRemovedItems = new HashSet<>();

    /// Creates a new coordinator and registers it as a [ClientStageMirror#SHARED] refresh listener.
    public JeiStageVisibilityCoordinator() {
        ClientStageMirror.SHARED.addViewerRefreshListener(this::sync);
    }

    /// Clears the active runtime reference and all per-session tracking state.
    public void resetSession() {
        synchronized (lock) {
            activeRuntime = null;
            clearTrackedStateLocked();
        }
    }

    /// Records or clears an item ID statically removed by script events during runtime setup.
    public void markStaticItemRemoval(NekoId itemId, boolean removed) {
        synchronized (lock) {
            if (removed) {
                staticallyRemovedItems.add(itemId);
            } else {
                staticallyRemovedItems.remove(itemId);
            }
        }
    }

    /// Binds the active [IJeiRuntime] after static setup and synchronizes stage visibility.
    public void activateRuntime(IJeiRuntime runtime) {
        synchronized (lock) {
            activeRuntime = runtime;
            syncLocked(runtime);
        }
    }

    /// Resets per-session tracking state, binds `runtime`, and synchronizes stage visibility.
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        synchronized (lock) {
            activeRuntime = null;
            clearTrackedStateLocked();
            activeRuntime = runtime;
            syncLocked(runtime);
        }
    }

    /// Clears the active runtime reference and all per-session tracking state on teardown.
    public void onRuntimeUnavailable() {
        resetSession();
    }

    /// Synchronizes dynamic stage-gated item and recipe visibility in JEI against
    /// [ClientStageMirror#SHARED]. Safe to invoke when JEI runtime is not yet available.
    public void sync() {
        synchronized (lock) {
            IJeiRuntime runtime = activeRuntime;
            if (runtime == null) {
                return;
            }
            syncLocked(runtime);
        }
    }

    /// Extracts the canonical [NekoId] for a non-empty [ItemStack], or `null` if unavailable.
    public static @Nullable NekoId itemIdOf(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (key == null || key.getNamespace().isBlank() || key.getPath().isBlank()) {
            return null;
        }
        return MinecraftStageRegistryAccess.fromMcId(key);
    }

    private void clearTrackedStateLocked() {
        hiddenItems.clear();
        hiddenRecipes.clear();
        hiddenCategories.clear();
        syncedHiddenRecipeIds.clear();
        staticallyRemovedItems.clear();
    }

    private void syncLocked(IJeiRuntime runtime) {
        syncItems(runtime.getIngredientManager(), ClientStageMirror.SHARED.hiddenItems());
        syncRecipes(runtime.getRecipeManager(), ClientStageMirror.SHARED.hiddenRecipes());
    }

    private void syncItems(IIngredientManager ingredientManager, Set<NekoId> desiredHiddenItems) {
        List<ItemStack> toRestore = new ArrayList<>();
        Iterator<Map.Entry<NekoId, List<ItemStack>>> iterator = hiddenItems.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<NekoId, List<ItemStack>> entry = iterator.next();
            if (!desiredHiddenItems.contains(entry.getKey())) {
                toRestore.addAll(entry.getValue());
                iterator.remove();
            }
        }
        if (!toRestore.isEmpty()) {
            ingredientManager.addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, toRestore);
        }

        Set<NekoId> newlyHiddenIds = new LinkedHashSet<>();
        for (NekoId itemId : desiredHiddenItems) {
            if (itemId != null && !hiddenItems.containsKey(itemId)) {
                newlyHiddenIds.add(itemId);
            }
        }
        if (newlyHiddenIds.isEmpty()) {
            return;
        }

        Map<NekoId, List<ItemStack>> matchedById = new LinkedHashMap<>();
        for (ItemStack stack : ingredientManager.getAllIngredients(VanillaTypes.ITEM_STACK)) {
            NekoId stackId = itemIdOf(stack);
            if (stackId != null && newlyHiddenIds.contains(stackId)) {
                matchedById.computeIfAbsent(stackId, unused -> new ArrayList<>()).add(stack);
            }
        }

        List<ItemStack> toRemove = new ArrayList<>();
        for (NekoId itemId : newlyHiddenIds) {
            List<ItemStack> stacks = matchedById.get(itemId);
            if ((stacks == null || stacks.isEmpty()) && !staticallyRemovedItems.contains(itemId)) {
                Identifier nativeId = MinecraftStageRegistryAccess.toMcId(itemId);
                Item item = BuiltInRegistries.ITEM.getOptional(nativeId).orElse(null);
                if (item != null) {
                    ItemStack fallback = new ItemStack(item);
                    if (!fallback.isEmpty()) {
                        stacks = List.of(fallback);
                    }
                }
            }
            if (stacks != null && !stacks.isEmpty()) {
                List<ItemStack> recorded = List.copyOf(stacks);
                hiddenItems.put(itemId, recorded);
                toRemove.addAll(recorded);
            } else {
                hiddenItems.put(itemId, List.of());
            }
        }
        if (!toRemove.isEmpty()) {
            ingredientManager.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, toRemove);
        }
    }

    private void syncRecipes(IRecipeManager recipeManager, Set<NekoId> desiredHiddenRecipeIds) {
        if (desiredHiddenRecipeIds.equals(syncedHiddenRecipeIds)) {
            return;
        }

        boolean hasNewLocks = false;
        for (NekoId recipeId : desiredHiddenRecipeIds) {
            if (recipeId != null && !syncedHiddenRecipeIds.contains(recipeId)) {
                hasNewLocks = true;
                break;
            }
        }

        Set<IRecipeCategory<?>> categories = new LinkedHashSet<>(hiddenCategories.values());
        if (hasNewLocks) {
            categories.addAll(recipeManager.createRecipeCategoryLookup().get().toList());
        }
        for (IRecipeCategory<?> category : categories) {
            syncCategoryRecipes(recipeManager, category, desiredHiddenRecipeIds, hasNewLocks);
        }

        syncedHiddenRecipeIds.clear();
        for (NekoId recipeId : desiredHiddenRecipeIds) {
            if (recipeId != null) {
                syncedHiddenRecipeIds.add(recipeId);
            }
        }
    }

    private <T> void syncCategoryRecipes(
            IRecipeManager recipeManager,
            IRecipeCategory<T> category,
            Set<NekoId> desiredHiddenRecipeIds,
            boolean scanNewLocks
    ) {
        var recipeType = category.getRecipeType();
        Map<NekoId, List<Object>> hiddenById = hiddenRecipes.get(recipeType);
        if (hiddenById != null && !hiddenById.isEmpty()) {
            List<T> toUnhide = new ArrayList<>();
            Iterator<Map.Entry<NekoId, List<Object>>> iterator = hiddenById.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<NekoId, List<Object>> entry = iterator.next();
                if (!desiredHiddenRecipeIds.contains(entry.getKey())) {
                    for (Object rawRecipe : entry.getValue()) {
                        @SuppressWarnings("unchecked")
                        T typedRecipe = (T) rawRecipe;
                        toUnhide.add(typedRecipe);
                    }
                    iterator.remove();
                }
            }
            if (!toUnhide.isEmpty()) {
                recipeManager.unhideRecipes(recipeType, toUnhide);
            }
            if (hiddenById.isEmpty()) {
                hiddenRecipes.remove(recipeType);
                hiddenCategories.remove(recipeType);
                hiddenById = null;
            }
        }

        if (!scanNewLocks || desiredHiddenRecipeIds.isEmpty()) {
            return;
        }

        IRecipeLookup<T> lookup = recipeManager.createRecipeLookup(recipeType);
        List<T> toHide = new ArrayList<>();
        for (T recipe : lookup.get().toList()) {
//? if >=26 {
            Identifier id = category.getIdentifier(recipe);
//?} else {
            /*Identifier id = category.getRegistryName(recipe);
*///?}
            if (id == null || id.getNamespace().isBlank() || id.getPath().isBlank()) {
                continue;
            }
            NekoId nekoId = MinecraftStageRegistryAccess.fromMcId(id);
            if (!desiredHiddenRecipeIds.contains(nekoId)) {
                continue;
            }
            if (hiddenById == null) {
                hiddenById = new LinkedHashMap<>();
                hiddenRecipes.put(recipeType, hiddenById);
                hiddenCategories.put(recipeType, category);
            }
            List<Object> bucket = hiddenById.computeIfAbsent(nekoId, unused -> new ArrayList<>());
            if (!bucket.contains(recipe)) {
                bucket.add(recipe);
                toHide.add(recipe);
            }
        }
        if (!toHide.isEmpty()) {
            recipeManager.hideRecipes(recipeType, toHide);
        }
    }
}
