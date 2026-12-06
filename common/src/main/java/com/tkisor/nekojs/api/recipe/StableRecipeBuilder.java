package com.tkisor.nekojs.api.recipe;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;

/// Portable fluent builder returned by [StableRecipeEvent] recipe creation methods.
@Doc("Portable fluent builder for configuring a recipe created through StableRecipeEvent.")
public interface StableRecipeBuilder {
    /// Sets the recipe identifier (`namespace:path`, or `path` under `nekojs:`).
    @Doc("Sets the recipe identifier.")
    @Param(name = "id", value = "recipe identifier")
    @Return("this builder")
    StableRecipeBuilder id(String id);

    /// Sets the recipe book grouping name.
    @Doc("Sets the recipe book group.")
    @Param(name = "group", value = "recipe book group name")
    @Return("this builder")
    StableRecipeBuilder group(String group);

    /// Gates this recipe behind a player progression stage.
    @Doc("Gates this recipe behind a player progression stage.")
    @Param(name = "stage", value = "required non-blank stage name")
    @Return("this builder")
    StableRecipeBuilder stage(String stage);

    /// Gates this recipe behind a progression stage in the given scope (`player`, `server`, `either`, or `both`).
    @Doc("Gates this recipe behind a progression stage in the specified evaluation scope.")
    @Param(name = "stage", value = "required non-blank stage name")
    @Param(name = "scope", value = "stage evaluation scope ('player', 'server', 'either', or 'both')")
    @Return("this builder")
    StableRecipeBuilder stage(String stage, String scope);
}
