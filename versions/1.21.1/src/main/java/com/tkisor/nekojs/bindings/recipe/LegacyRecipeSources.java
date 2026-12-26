package com.tkisor.nekojs.bindings.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.tkisor.nekojs.platform.compat.McRecipeConditions;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.conditions.ConditionalOps;
import net.neoforged.neoforge.common.conditions.ICondition;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/// Keeps the datapack baseline for script replays, including recipes scripts can repair by ID.
public final class LegacyRecipeSources {
    private final Map<ResourceLocation, JsonElement> recipes = new HashMap<>();
    private final Set<ResourceLocation> rejected = new HashSet<>();

    public void capture(Map<ResourceLocation, JsonElement> sources, Set<ResourceLocation> loaded,
                        ConditionalOps<JsonElement> ops) {
        recipes.clear();
        rejected.clear();
        sources.forEach((id, json) -> {
            if (id.getPath().startsWith("_")) return;
            if (!loaded.contains(id)) {
                // NeoForge omits both disabled recipes and decode failures. Only the latter are editable.
                try {
                    if (!ICondition.conditionsMatched(ops, json)) return;
                } catch (IllegalArgumentException | JsonParseException invalidCondition) {
                    // RecipeManager already reported the malformed condition during this load.
                    return;
                }
                rejected.add(id);
            }
            recipes.put(id, McRecipeConditions.recipeBody(json));
        });
    }

    public Map<ResourceLocation, JsonElement> recipes() {
        return Collections.unmodifiableMap(recipes);
    }

    /// Keep script additions and changes subject to the final strict decode, even for a previously rejected ID.
    public void prepareForDecode(RecipeEventJS event) {
        event.prepareRecipesForDecode();
        for (ResourceLocation id : rejected) {
            if (recipes.get(id).equals(event.getFinalJsons().get(id))) event.removeById(id.toString());
        }
        McRecipeConditions.filter(event.getFinalJsons(), event.registryAccess(), recipes);
    }
}
