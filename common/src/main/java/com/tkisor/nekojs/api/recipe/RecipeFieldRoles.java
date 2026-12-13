package com.tkisor.nekojs.api.recipe;

import com.tkisor.nekojs.api.recipe.definition.RecipeFieldRole;

import java.util.Set;

/// Infers input and output roles for recipe schemas.
public final class RecipeFieldRoles {

    /// Outputs match the prefix `result` or the names `output` and `outputs`. Inputs match
    /// the prefix `ingredient` or the names `input`, `inputs`, `key`, `pattern`, `template`,
    /// `base` and `addition`. Other names and `null` map to `OTHER`.
    public static RecipeFieldRole roleOfName(String name) {
        if (name == null) {
            return RecipeFieldRole.OTHER;
        }
        if (name.equals("result") || name.equals("results") || name.equals("output") || name.equals("outputs")
                || name.startsWith("result")) {
            return RecipeFieldRole.OUTPUT;
        }
        if (name.equals("ingredient") || name.equals("ingredients") || name.equals("input") || name.equals("inputs")
                || name.equals("key") || name.equals("pattern")
                || name.equals("template") || name.equals("base") || name.equals("addition")
                || name.startsWith("ingredient")) {
            return RecipeFieldRole.INPUT;
        }
        return RecipeFieldRole.OTHER;
    }

    private RecipeFieldRoles() {
    }
}
