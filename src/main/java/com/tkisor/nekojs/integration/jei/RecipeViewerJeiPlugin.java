//? if neoforge {
package com.tkisor.nekojs.integration.jei;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.bindings.event.RecipeViewerEvents;
import com.tkisor.nekojs.js.type_adapter.ItemStackAdapter;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.wrapper.fluid.FluidResolver;
import com.tkisor.nekojs.wrapper.viewer.RecipeViewerCategoryListJS;
import com.tkisor.nekojs.wrapper.viewer.RecipeViewerEntryListJS;
import com.tkisor.nekojs.wrapper.viewer.RecipeViewerInformationJS;
import com.tkisor.nekojs.wrapper.viewer.RecipeViewerRecipeListJS;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.IRecipeLookup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/// JEI integration plugin: posts [RecipeViewerEvents] script events when the JEI runtime rebuilds
/// (resource reload), applies static script modifications, and delegates dynamic stage-gated item
/// and recipe visibility to [JeiStageVisibilityCoordinator].
@JeiPlugin
public class RecipeViewerJeiPlugin implements IModPlugin {
    public static final Identifier ID = Identifier.fromNamespaceAndPath(NekoJS.MODID, "jei");

    private static final JeiStageVisibilityCoordinator STAGE_VISIBILITY = new JeiStageVisibilityCoordinator();

    @Override
    public Identifier getPluginUid() {
        return ID;
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        RecipeViewerInformationJS event = new RecipeViewerInformationJS();
        RecipeViewerEvents.ADD_INFORMATION.post(event);

        List<Object> entries = event.entries();
        List<List<String>> information = event.information();
        for (int i = 0; i < entries.size(); i++) {
            ItemStack stack = resolveItem(entries.get(i));
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            Component[] lines = information.get(i).stream()
                    .map(Component::literal)
                    .toArray(Component[]::new);
            registration.addIngredientInfo(stack, VanillaTypes.ITEM_STACK, lines);
        }
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        STAGE_VISIBILITY.resetSession();

        removeCategories(runtime.getRecipeManager());
        removeRecipes(runtime.getRecipeManager());
        removeEntries(runtime.getIngredientManager());
        addEntries(runtime.getIngredientManager());

        STAGE_VISIBILITY.activateRuntime(runtime);
    }

    @Override
    public void onRuntimeUnavailable() {
        STAGE_VISIBILITY.onRuntimeUnavailable();
    }

    /// Synchronizes dynamic stage-gated item and recipe visibility in JEI.
    public static void syncStageVisibility() {
        STAGE_VISIBILITY.sync();
    }

    private static Set<Identifier> parseIds(List<Object> values) {
        if (values.isEmpty()) return Set.of();
        Set<Identifier> ids = new HashSet<>();
        for (Object value : values) {
            ids.add(Identifier.parse(String.valueOf(value)));
        }
        return ids;
    }

    private void removeCategories(IRecipeManager recipeManager) {
        RecipeViewerCategoryListJS event = new RecipeViewerCategoryListJS();
        RecipeViewerEvents.REMOVE_CATEGORIES.post(event);
        Set<Identifier> ids = parseIds(event.categories());
        if (ids.isEmpty()) return;

        for (IRecipeCategory<?> category : recipeManager.createRecipeCategoryLookup().get().toList()) {
            if (ids.contains(category.getRecipeType().getUid())) {
                recipeManager.hideRecipeCategory(category.getRecipeType());
            }
        }
    }

    private void removeRecipes(IRecipeManager recipeManager) {
        RecipeViewerRecipeListJS event = new RecipeViewerRecipeListJS();
        RecipeViewerEvents.REMOVE_RECIPES.post(event);
        Set<Identifier> ids = parseIds(event.recipes());
        if (ids.isEmpty()) return;

        Object targetCategory = event.category();
        Identifier categoryId = targetCategory == null ? null : Identifier.parse(String.valueOf(targetCategory));
        Set<Identifier> globalIds = categoryId == null ? ids : parseIds(event.globalRecipes());

        for (IRecipeCategory<?> category : recipeManager.createRecipeCategoryLookup().get().toList()) {
            Set<Identifier> selected = category.getRecipeType().getUid().equals(categoryId) ? ids : globalIds;
            if (!selected.isEmpty()) hideRecipesFromCategory(recipeManager, category, selected);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void hideRecipesFromCategory(IRecipeManager recipeManager, IRecipeCategory category, Set<Identifier> ids) {
        IRecipeLookup lookup = recipeManager.createRecipeLookup(category.getRecipeType());
        List toHide = new ArrayList();
        for (Object recipe : lookup.get().toList()) {
//? if >=26 {
            Identifier id = category.getIdentifier(recipe);
//?} else {
            /*Identifier id = category.getRegistryName(recipe);
*///?}
            if (id != null && ids.contains(id)) {
                toHide.add(recipe);
            }
        }
        if (!toHide.isEmpty()) {
            recipeManager.hideRecipes(category.getRecipeType(), toHide);
        }
    }

    private void removeEntries(IIngredientManager ingredientManager) {
        applyEntries(ingredientManager, true);
    }

    private void addEntries(IIngredientManager ingredientManager) {
        applyEntries(ingredientManager, false);
    }

    private static void applyEntries(IIngredientManager ingredientManager, boolean remove) {
        RecipeViewerEntryListJS event = new RecipeViewerEntryListJS("item");
        if (remove) {
            RecipeViewerEvents.REMOVE_ENTRIES.post(event, "item");
        } else {
            RecipeViewerEvents.ADD_ENTRIES.post(event, "item");
        }
        List<ItemStack> stacks = new ArrayList<>();
        for (Object entry : event.entries()) {
            ItemStack stack = resolveItem(entry);
            if (stack != null && !stack.isEmpty()) {
                stacks.add(stack);
                NekoId itemId = JeiStageVisibilityCoordinator.itemIdOf(stack);
                if (itemId != null) {
                    STAGE_VISIBILITY.markStaticItemRemoval(itemId, remove);
                }
            }
        }
        if (!stacks.isEmpty()) {
            if (remove) {
                ingredientManager.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, stacks);
            } else {
                ingredientManager.addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, stacks);
            }
        }

        RecipeViewerEntryListJS fluidEvent = new RecipeViewerEntryListJS("fluid");
        if (remove) {
            RecipeViewerEvents.REMOVE_ENTRIES.post(fluidEvent, "fluid");
        } else {
            RecipeViewerEvents.ADD_ENTRIES.post(fluidEvent, "fluid");
        }
        List<FluidStack> fluids = new ArrayList<>();
        for (Object entry : fluidEvent.entries()) {
            FluidStack stack = resolveFluid(entry);
            if (stack != null && !stack.isEmpty()) {
                fluids.add(stack);
            }
        }
        if (!fluids.isEmpty()) {
            if (remove) {
                ingredientManager.removeIngredientsAtRuntime(NeoForgeTypes.FLUID_STACK, fluids);
            } else {
                ingredientManager.addIngredientsAtRuntime(NeoForgeTypes.FLUID_STACK, fluids);
            }
        }
    }

    /// Resolves a script entry into an ItemStack (id string / ItemStack / Item; FluidStack is ignored).
    private static ItemStack resolveItem(Object entry) {
        if (entry == null) {
            return null;
        }
        if (entry instanceof ItemStack stack) {
            return stack;
        }
        if (entry instanceof Item item) {
            return new ItemStack(item);
        }
        if (entry instanceof String id) {
            return ItemStackAdapter.stringToItemStack(id);
        }
        ScriptTypeEnv.logger(ScriptType.CLIENT).warn("Unsupported item entry type: {}", entry.getClass().getName());
        return null;
    }

    /** Resolves a script entry into a FluidStack (id string / FluidStack). */
    private static FluidStack resolveFluid(Object entry) {
        if (entry == null) {
            return null;
        }
        if (entry instanceof FluidStack stack) {
            return stack;
        }
        if (entry instanceof String id) {
            return FluidResolver.stackFromString(id);
        }
        ScriptTypeEnv.logger(ScriptType.CLIENT).warn("Unsupported fluid entry type: {}", entry.getClass().getName());
        return null;
    }
}
//?}
