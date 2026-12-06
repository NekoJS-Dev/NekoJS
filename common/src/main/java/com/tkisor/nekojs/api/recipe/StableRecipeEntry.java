package com.tkisor.nekojs.api.recipe;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;

/// Portable view of an existing recipe entry yielded by [StableRecipeEvent#forEach] and [StableRecipeEvent#modify].
@Doc("Portable view of an existing recipe entry for inspection, JSON edits, and removal.")
public interface StableRecipeEntry {
    /// Returns the namespaced recipe identifier.
    @Doc("Returns the namespaced recipe identifier.")
    @Return("recipe identifier")
    String id();

    /// Returns the recipe serializer type identifier, or an empty string if absent.
    @Doc("Returns the recipe type identifier.")
    @Return("recipe type identifier")
    String type();

    /// Returns the recipe book group, or an empty string if unset.
    @Doc("Returns the recipe book group.")
    @Return("recipe group name")
    String group();

    /// Sets the recipe book group on this recipe entry.
    @Doc("Sets the recipe book group.")
    @Param(name = "group", value = "recipe group name")
    @Return("this entry")
    StableRecipeEntry group(String group);

    /// Returns the serialized JSON string of this recipe entry.
    @Doc("Returns the serialized JSON string of this recipe.")
    @Return("recipe JSON string")
    String getJson();

    /// Replaces this recipe's JSON object with the given JSON object string.
    @Doc("Replaces this recipe's JSON payload with the given JSON object string.")
    @Param(name = "json", value = "valid JSON object string")
    void setJson(String json);

    /// Removes this recipe from the current reload batch.
    @Doc("Removes this recipe from the current reload batch.")
    void remove();
}
