package com.tkisor.nekojs.api.recipe.definition;

/// Identifies the fields targeted by `replaceInput` and `replaceOutput`.
/// A field's role is independent of its [RecipeFieldKind].
public enum RecipeFieldRole {
    INPUT,
    OUTPUT,
    OTHER
}
