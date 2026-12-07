package com.tkisor.nekojs.api.recipe;

/// Registrar for Java recipe namespace handlers behind `event.recipes.<namespace>.<method>(...)`.
@FunctionalInterface
public interface RecipeNamespaceRegister {
    /// Registers a Java handler entry for a recipe namespace.
    void register(RecipeNamespaceEntry entry);
}
