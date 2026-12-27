package com.tkisor.nekojs.wrapper.viewer;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/// Collects requests from all listeners of `RecipeViewerEvents.removeRecipes`.
/// Global requests apply everywhere. All targeted requests share the last selected category.
@Doc("Event object for RecipeViewerEvents.removeRecipes; collects recipe ids to hide.")
public final class RecipeViewerRecipeListJS {
    private Object category;
    private final List<Object> recipes = new ArrayList<>();
    private final List<Object> globalRecipes = new ArrayList<>();

    /** Removes a recipe from all categories. */
    @Doc("Removes a recipe from all categories.")
    @Param(name = "recipe", value = "recipe id like 'minecraft:xxx'")
    public void remove(Object recipe) {
        recipes.add(Objects.requireNonNull(recipe, "recipe"));
        globalRecipes.add(recipe);
    }

    /// Selects a viewer category such as `minecraft:crafting` for the targeted removals.
    @Doc("The last category applies to all removeFromCategory requests. Calls to remove still apply everywhere.")
    @Param(name = "category", value = "viewer category id like 'minecraft:crafting'")
    @Param(name = "recipe", value = "recipe id like 'minecraft:xxx'")
    public void removeFromCategory(Object category, Object recipe) {
        Objects.requireNonNull(recipe, "recipe");
        this.category = Objects.requireNonNull(category, "category");
        recipes.add(recipe);
    }

    /** Returns the target category, or {@code null} when none was set. */
    @Doc("Returns the targeted category, when one was set via removeFromCategory.")
    @Return("the last targeted category, or null if none was set")
    public Object category() {
        return category;
    }

    /** The collected recipes, as a read-only view. */
    @Doc("Returns the collected recipes.")
    @Return("a copy of the collected recipes")
    public List<Object> recipes() {
        return List.copyOf(recipes);
    }

    /// The requests that must also be applied outside the target category.
    @HideFromJS
    public List<Object> globalRecipes() {
        return List.copyOf(globalRecipes);
    }
}
