package dev.latvian.mods.kubejs.recipe.filter;

import dev.latvian.mods.rhino.Context;

/// Exposes the script context for recipe matching.
public interface RecipeMatchContext {
    Context cx();
}
