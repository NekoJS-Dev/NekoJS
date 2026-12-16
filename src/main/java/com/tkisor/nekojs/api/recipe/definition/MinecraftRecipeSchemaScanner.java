//~ mc_legacy_api
package com.tkisor.nekojs.api.recipe.definition;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.MapCodec;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeTypes;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.RecipeSerializer;

/// Shared registry scan for both loaders. Explicit vanilla contracts take precedence
/// over inferred signatures so their script argument order and defaults stay stable.
public final class MinecraftRecipeSchemaScanner {
    // Match the public RecipeEventJS shortcuts even where cookingtime has no codec default.
    private static final Map<String, Map<String, JsonElement>> COOKING_DEFAULTS = Map.of(
            "minecraft:smelting", cookingDefaults(200),
            "minecraft:blasting", cookingDefaults(100),
            "minecraft:smoking", cookingDefaults(100),
            "minecraft:campfire_cooking", cookingDefaults(600));
    private static volatile RecipeTypeDefinitionRegistry discovered;

    private MinecraftRecipeSchemaScanner() {}

    private static Map<String, JsonElement> cookingDefaults(int ticks) {
        return Map.of("experience", new JsonPrimitive(0.1F), "cookingtime", new JsonPrimitive(ticks));
    }

    static RecipeTypeDefinitionRegistry definitions(DiscoveredRecipeTypes types) {
        return RecipeSchemaAutoDiscovery.discover(() -> types, COOKING_DEFAULTS);
    }

    /// The built-in serializer registry is frozen by the first resource bind. Data packs can
    /// change independently on subsequent reloads and remain in their own higher-priority layer.
    public static synchronized void install() {
        if (discovered == null) {
            discovered = definitions(scan());
        }
        RecipeTypeDefinitionStorage.setAutoDiscovered(discovered);
    }

    /// An explicit override with the same name owns its own argument contract.
    public static boolean isDiscovered(RecipeTypeDefinition definition) {
        var registry = discovered;
        return registry != null && registry.get(definition.namespace(), definition.name()) == definition;
    }

    public static DiscoveredRecipeTypes scan() {
        var types = new LinkedHashMap<String, List<DiscoveredRecipeKey>>();
        for (var entry : BuiltInRegistries.RECIPE_SERIALIZER.entrySet()) {
            Identifier id = entry.getKey().identifier();
            var keys = extractKeys(id, entry.getValue());
            if (!keys.isEmpty()) types.put(id.toString(), keys);
        }
        return DiscoveredRecipeTypes.of(types);
    }

    static List<DiscoveredRecipeKey> extractKeys(Identifier id, RecipeSerializer<?> serializer) {
        Identifier registeredId = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
        return keysFor(registeredId == null ? id : registeredId, serializer::codec);
    }

    static List<DiscoveredRecipeKey> keysFor(Identifier id, Supplier<MapCodec<?>> codec) {
        try {
            if (id.getNamespace().equals("minecraft")) {
                var crafting = VanillaCraftingSchemaKeys.forPath(id.getPath());
                if (!crafting.isEmpty()) return crafting;
                if (COOKING_DEFAULTS.containsKey(id.toString())) {
                    return List.of(DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK),
                            DiscoveredRecipeKey.required("ingredient", RecipeFieldKind.INGREDIENT),
                            DiscoveredRecipeKey.optional("experience", RecipeFieldKind.NUMBER),
                            DiscoveredRecipeKey.optional("cookingtime", RecipeFieldKind.INT));
                }
                if (id.getPath().equals("stonecutting")) {
                    return List.of(DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK),
                            DiscoveredRecipeKey.required("ingredient", RecipeFieldKind.INGREDIENT));
                }
            }

            if (!RecipeCodecIntrospector.simpleName(id.getNamespace())
                    || !RecipeCodecIntrospector.simpleName(id.getPath())) return List.of();
            return RecipeCodecIntrospector.inspectRegistered(codec.get());
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            // A serializer may recurse in keys() before the bounded decoder walk starts.
            NekoJS.LOGGER.debug("[NEKO-5005] Skipped automatic recipe schema for serializer {}", id, failure);
            return List.of();
        }
    }
}
