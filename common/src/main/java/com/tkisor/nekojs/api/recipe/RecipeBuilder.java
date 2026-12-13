package com.tkisor.nekojs.api.recipe;

/// Applies schema-defined recipe fields through [#setPath].
public interface RecipeBuilder {
    RecipeBuilder setPath(String path, RecipeJsonValue value);
}
