package com.tkisor.nekojs.api.recipe;

/// Recipe creation diagnostics. `scriptId` identifies the source script or is `null` when unknown.
public record RecipeCreationContext(String api, String type, String prefix, String scriptId) {
    public static RecipeCreationContext of(String api, String type, String prefix) {
        return new RecipeCreationContext(api, type, prefix, null);
    }

    public static RecipeCreationContext of(String api, String type, String prefix, String scriptId) {
        return new RecipeCreationContext(api, type, prefix, scriptId);
    }

    public RecipeCreationContext withScriptId(String scriptId) {
        return new RecipeCreationContext(api, type, prefix, scriptId);
    }

    public String describe(String id) {
        String base = "id=" + id + ", type=" + type + ", api=" + api + ", prefix=" + prefix;
        return scriptId == null ? base : base + ", script=" + scriptId;
    }
}
