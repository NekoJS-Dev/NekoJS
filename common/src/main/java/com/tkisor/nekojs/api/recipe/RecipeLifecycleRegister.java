package com.tkisor.nekojs.api.recipe;

import java.util.function.Consumer;

/// Registrar for recipe lifecycle hooks executed around recipe loading.
public interface RecipeLifecycleRegister {
    /// Registers a callback invoked before recipe loading begins.
    void beforeRecipeLoading(Consumer<RecipeLifecycleContext> hook);

    /// Registers a callback invoked after all recipe registration completes.
    void afterRecipes(Consumer<RecipeLifecycleContext> hook);
}
