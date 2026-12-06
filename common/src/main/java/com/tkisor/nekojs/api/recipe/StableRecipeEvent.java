package com.tkisor.nekojs.api.recipe;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/// Portable server-side recipe modification event exposed on `nekojs:event/stable`.
@Doc("Portable server-side recipe modification event for querying, creating, filtering, replacing, and gating recipes.")
public interface StableRecipeEvent {
    /// Returns all currently present recipe identifiers in this reload batch.
    @Doc("Returns all recipe identifiers currently in this reload batch.")
    @Return("set of recipe identifiers")
    Set<String> ids();

    /// Returns the number of recipes currently in this reload batch.
    @Doc("Returns the total number of recipes currently in this reload batch.")
    @Return("recipe count")
    int count();

    /// Returns whether a recipe with the given identifier exists.
    @Doc("Checks whether a recipe with the given identifier exists.")
    @Param(name = "id", value = "recipe identifier")
    @Return("true if present")
    boolean exists(String id);

    /// Returns the serialized JSON string for the given recipe identifier, or `null` if absent.
    @Doc("Returns the serialized JSON string for the given recipe identifier, or null if absent.")
    @Param(name = "id", value = "recipe identifier")
    @Return("recipe JSON string or null")
    String getJson(String id);

    /// Inserts or replaces the raw JSON payload for the given recipe identifier.
    @Doc("Inserts or replaces the raw JSON payload for a recipe identifier.")
    @Param(name = "id", value = "recipe identifier")
    @Param(name = "json", value = "recipe JSON string")
    void setJson(String id, String json);

    /// Removes a recipe by its identifier if present.
    @Doc("Removes a recipe by identifier.")
    @Param(name = "id", value = "recipe identifier")
    void removeById(String id);

    /// Serializes all currently present recipes as a JSON object string keyed by recipe identifier.
    @Doc("Returns all recipes serialized as a JSON object string keyed by recipe identifier.")
    @Return("JSON object string")
    String dump();

    /// Logs all currently present recipes to the server log.
    @Doc("Logs all currently present recipes to the server log.")
    void print();

    /// Registers a shapeless crafting recipe from string item/tag specifiers.
    @Doc("Registers a shapeless crafting recipe.")
    @Param(name = "result", value = "output item string (optionally counted, e.g. '4x minecraft:stick')")
    @Param(name = "ingredients", value = "1 to 9 ingredient strings (items, '#tags', or counted '2x ...')")
    @Return("fluent recipe builder")
    StableRecipeBuilder shapeless(String result, List<String> ingredients);

    /// Registers a shaped crafting recipe from pattern rows and single-character ingredient keys.
    @Doc("Registers a shaped crafting recipe.")
    @Param(name = "result", value = "output item string (optionally counted)")
    @Param(name = "pattern", value = "1 to 3 pattern row strings")
    @Param(name = "keys", value = "map from single-character pattern key to ingredient string")
    @Return("fluent recipe builder")
    StableRecipeBuilder shaped(String result, List<String> pattern, Map<String, String> keys);

    /// Registers a furnace smelting recipe with default experience (`0.1`) and cooking time (`200`).
    @Doc("Registers a smelting recipe with default experience (0.1) and cooking time (200).")
    @Param(name = "result", value = "output item string")
    @Param(name = "ingredient", value = "input ingredient string")
    @Return("fluent recipe builder")
    StableRecipeBuilder smelting(String result, String ingredient);

    /// Registers a furnace smelting recipe with explicit experience and cooking time in ticks.
    @Doc("Registers a smelting recipe with explicit experience and cooking time.")
    @Param(name = "result", value = "output item string")
    @Param(name = "ingredient", value = "input ingredient string")
    @Param(name = "xp", value = "experience rewarded")
    @Param(name = "cookingTime", value = "cooking duration in ticks")
    @Return("fluent recipe builder")
    StableRecipeBuilder smelting(String result, String ingredient, float xp, int cookingTime);

    /// Registers a blast furnace recipe with default experience (`0.1`) and cooking time (`100`).
    @Doc("Registers a blasting recipe with default experience (0.1) and cooking time (100).")
    @Param(name = "result", value = "output item string")
    @Param(name = "ingredient", value = "input ingredient string")
    @Return("fluent recipe builder")
    StableRecipeBuilder blasting(String result, String ingredient);

    /// Registers a blast furnace recipe with explicit experience and cooking time in ticks.
    @Doc("Registers a blasting recipe with explicit experience and cooking time.")
    @Param(name = "result", value = "output item string")
    @Param(name = "ingredient", value = "input ingredient string")
    @Param(name = "xp", value = "experience rewarded")
    @Param(name = "cookingTime", value = "cooking duration in ticks")
    @Return("fluent recipe builder")
    StableRecipeBuilder blasting(String result, String ingredient, float xp, int cookingTime);

    /// Registers a smoker recipe with default experience (`0.1`) and cooking time (`100`).
    @Doc("Registers a smoking recipe with default experience (0.1) and cooking time (100).")
    @Param(name = "result", value = "output item string")
    @Param(name = "ingredient", value = "input ingredient string")
    @Return("fluent recipe builder")
    StableRecipeBuilder smoking(String result, String ingredient);

    /// Registers a campfire cooking recipe with default experience (`0.1`) and cooking time (`600`).
    @Doc("Registers a campfire cooking recipe with default experience (0.1) and cooking time (600).")
    @Param(name = "result", value = "output item string")
    @Param(name = "ingredient", value = "input ingredient string")
    @Return("fluent recipe builder")
    StableRecipeBuilder campfireCooking(String result, String ingredient);

    /// Registers a custom recipe with an explicit serializer `type` and JSON object body.
    @Doc("Registers a custom recipe with an explicit type and JSON object body.")
    @Param(name = "type", value = "namespaced recipe serializer type")
    @Param(name = "value", value = "recipe JSON object")
    @Return("fluent recipe builder")
    StableRecipeBuilder custom(String type, RecipeJsonValue value);

    /// Registers a custom recipe from a JSON object that already declares a string `type` field.
    @Doc("Registers a custom recipe from a JSON object declaring a string 'type' field.")
    @Param(name = "value", value = "recipe JSON object containing 'type'")
    @Return("fluent recipe builder")
    StableRecipeBuilder custom(RecipeJsonValue value);

    /// Removes all recipes matching the structured filter map and returns the number removed.
    @Doc("Removes all recipes matching the filter object and returns the number removed.")
    @Param(name = "filter", value = "structured recipe filter map")
    @Return("number of removed recipes")
    int remove(Map<String, ?> filter);

    /// Removes all recipes matching the identifier filter string and returns the number removed.
    @Doc("Removes all recipes matching the recipe id expression and returns the number removed.")
    @Param(name = "filter", value = "recipe id or filter expression string")
    @Return("number of removed recipes")
    int remove(String filter);

    /// Replaces matching input ingredients in filtered recipes and returns the number of modified recipes.
    @Doc("Replaces matching input ingredients in filtered recipes and returns the number of modified recipes.")
    @Param(name = "filter", value = "structured recipe filter map")
    @Param(name = "match", value = "ingredient string to match")
    @Param(name = "replacement", value = "replacement ingredient string")
    @Return("number of modified recipes")
    int replaceInput(Map<String, ?> filter, String match, String replacement);

    /// Replaces matching outputs in filtered recipes and returns the number of modified recipes.
    @Doc("Replaces matching outputs in filtered recipes and returns the number of modified recipes.")
    @Param(name = "filter", value = "structured recipe filter map")
    @Param(name = "match", value = "ingredient string matching existing outputs")
    @Param(name = "replacement", value = "replacement output item string")
    @Return("number of modified recipes")
    int replaceOutput(Map<String, ?> filter, String match, String replacement);

    /// Visits every recipe matching the filter and returns the number of matched recipes.
    @Doc("Invokes action for each recipe matching the filter and returns the matched count.")
    @Param(name = "filter", value = "structured recipe filter map")
    @Param(name = "action", value = "callback receiving each matched StableRecipeEntry")
    @Return("number of matched recipes")
    int forEach(Map<String, ?> filter, Consumer<StableRecipeEntry> action);

    /// Alias for [#forEach]: visits every recipe matching the filter and returns the number of matched recipes.
    @Doc("Alias for forEach: modifies each recipe matching the filter and returns the matched count.")
    @Param(name = "filter", value = "structured recipe filter map")
    @Param(name = "action", value = "callback receiving each matched StableRecipeEntry")
    @Return("number of matched recipes")
    int modify(Map<String, ?> filter, Consumer<StableRecipeEntry> action);

    /// Gates all recipes matching the string-conditioned filter behind a player progression stage.
    @Doc("Gates matching recipes behind a player progression stage.")
    @Param(name = "filter", value = "string-conditioned recipe filter map")
    @Param(name = "stage", value = "required non-blank stage name")
    @Return("number of gated recipes")
    int stage(Map<String, String> filter, String stage);

    /// Gates all recipes matching the string-conditioned filter behind a progression stage in the given scope.
    @Doc("Gates matching recipes behind a progression stage in the given scope.")
    @Param(name = "filter", value = "string-conditioned recipe filter map")
    @Param(name = "stage", value = "required non-blank stage name")
    @Param(name = "scope", value = "stage evaluation scope ('player', 'server', 'either', or 'both')")
    @Return("number of gated recipes")
    int stage(Map<String, String> filter, String stage, String scope);
}
