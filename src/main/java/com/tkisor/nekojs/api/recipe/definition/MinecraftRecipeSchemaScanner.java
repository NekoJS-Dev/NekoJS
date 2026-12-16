//? if neoforge {
//~ mc_legacy_api
// This file turns on file-level mc_legacy_api: the 26.x live form has no .identifier(), and the
// 1.21.1 evaluated form has none either.
package com.tkisor.nekojs.api.recipe.definition;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.RecipeSerializer;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.NekoJS;

public final class MinecraftRecipeSchemaScanner {

    public static RecipeSchemaAutoDiscovery.DiscoveredRecipeTypes scan() {
        Map<String, List<RecipeSchemaAutoDiscovery.DiscoveredRecipeKey>> types = new LinkedHashMap<>();

        for (var entry : BuiltInRegistries.RECIPE_SERIALIZER.entrySet()) {
            Identifier id = entry.getKey().identifier();
            RecipeSerializer<?> serializer = entry.getValue();
            String typeKey = id.toString();

            try {
                List<RecipeSchemaAutoDiscovery.DiscoveredRecipeKey> keys = extractKeys(id, serializer);
                if (!keys.isEmpty()) {
                    types.put(typeKey, keys);
                }
            } catch (Exception ignored) {
                // Codec introspection failed; skip this type
                types.put(typeKey, List.of(
                        RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("json", RecipeFieldKind.JSON)
                ));
            }
        }

        return RecipeSchemaAutoDiscovery.DiscoveredRecipeTypes.of(types);
    }

    /// Resolve vanilla crafting contracts by the registered serializer's ID.
    static List<RecipeSchemaAutoDiscovery.DiscoveredRecipeKey> extractKeys(Identifier id, RecipeSerializer<?> serializer) {
        Identifier registeredId = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
        if (registeredId != null && registeredId.getNamespace().equals("minecraft")) {
            var crafting = VanillaCraftingSchemaKeys.forPath(registeredId.getPath());
            if (!crafting.isEmpty()) return crafting;
        }
        return extractKeys(id, serializer.codec());
    }

    private static List<RecipeSchemaAutoDiscovery.DiscoveredRecipeKey> extractKeys(Identifier id, MapCodec<?> codec) {
        List<RecipeSchemaAutoDiscovery.DiscoveredRecipeKey> keys = new ArrayList<>();

        try {
            // Try to access the codec's internal fields via reflection
            for (Field field : codec.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                Object val = field.get(codec);
                if (val instanceof Codec<?> inner) {
                    keys.add(new RecipeSchemaAutoDiscovery.DiscoveredRecipeKey(
                            field.getName(), inferKind(inner), false, false));
                }
            }
        } catch (Exception ignored) {
            // Reflection failed
            NekoJS.LOGGER.debug("MinecraftRecipeSchemaScanner: codec field introspection failed for " + id, ignored);
        }

        // Fallback: if no keys were extracted, try common field name patterns
        if (keys.isEmpty()) {
            keys.addAll(inferFromCommonPatterns(id));
        }

        return keys;
    }

    private static List<RecipeSchemaAutoDiscovery.DiscoveredRecipeKey> inferFromCommonPatterns(Identifier id) {
        List<RecipeSchemaAutoDiscovery.DiscoveredRecipeKey> keys = new ArrayList<>();
        String path = id.getPath();

        // Common recipe type patterns
        if (path.contains("smelt") || path.contains("blast") || path.contains("smok") || path.contains("campfire")) {
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("ingredient", RecipeFieldKind.INGREDIENT));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.optional("experience", RecipeFieldKind.NUMBER));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.optional("cookingtime", RecipeFieldKind.INT));
        } else if (path.contains("stonecutting")) {
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("ingredient", RecipeFieldKind.INGREDIENT));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK));
        } else if (path.contains("smithing")) {
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("template", RecipeFieldKind.INGREDIENT));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("base", RecipeFieldKind.INGREDIENT));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("addition", RecipeFieldKind.INGREDIENT));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK));
        } else {
            // Generic: single input + output
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("ingredient", RecipeFieldKind.INGREDIENT));
            keys.add(RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK));
        }

        return keys;
    }

    private static RecipeFieldKind inferKind(Codec<?> codec) {
        // Check known codec types
        String className = codec.getClass().getName();

        if (className.contains("Ingredient")) return RecipeFieldKind.INGREDIENT;
        if (className.contains("ItemStack")) return RecipeFieldKind.ITEM_STACK;
        if (className.contains("FluidStack")) return RecipeFieldKind.FLUID_STACK;
        if (className.contains("FluidIngredient") || className.contains("SizedFluid")) return RecipeFieldKind.FLUID_INGREDIENT;

        // Fallback to common number/string codecs
        if (className.contains("Int")) return RecipeFieldKind.INT;
        if (className.contains("Float") || className.contains("Double")) return RecipeFieldKind.NUMBER;
        if (className.contains("Bool")) return RecipeFieldKind.BOOLEAN;
        if (className.contains("String")) return RecipeFieldKind.STRING;

        return RecipeFieldKind.JSON;
    }
}
//?}
