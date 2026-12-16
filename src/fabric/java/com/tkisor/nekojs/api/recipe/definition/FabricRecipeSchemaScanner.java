package com.tkisor.nekojs.api.recipe.definition;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeTypes;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/// Discovers recipe schemas after Fabric finishes registering serializers.
public final class FabricRecipeSchemaScanner {
    private static final Pattern SIMPLE_NAME = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");
    private static volatile RecipeTypeDefinitionRegistry discovered;

    private FabricRecipeSchemaScanner() {}

    /// The built-in serializer registry is frozen by the first resource bind. Data packs can
    /// change independently on subsequent reloads and remain in their own higher-priority layer.
    public static synchronized void install() {
        if (discovered == null) {
            discovered = RecipeSchemaAutoDiscovery.discover(FabricRecipeSchemaScanner::scan);
        }
        RecipeTypeDefinitionStorage.setAutoDiscovered(discovered);
    }

    /// An explicit override with the same name owns its own argument contract.
    public static boolean isDiscovered(RecipeTypeDefinition definition) {
        var registry = discovered;
        return registry != null && registry.get(definition.namespace(), definition.name()) == definition;
    }

    private static DiscoveredRecipeTypes scan() {
        var types = new LinkedHashMap<String, List<DiscoveredRecipeKey>>();
        for (var entry : BuiltInRegistries.RECIPE_SERIALIZER.entrySet()) {
            Identifier id = entry.getKey().identifier();
            var keys = keysFor(id, () -> entry.getValue().codec());
            if (!keys.isEmpty()) types.put(id.toString(), keys);
        }
        return DiscoveredRecipeTypes.of(types);
    }

    static List<DiscoveredRecipeKey> keysFor(Identifier id, Supplier<MapCodec<?>> codec) {
        try {
            if (id.getNamespace().equals("minecraft")) {
                var crafting = VanillaCraftingSchemaKeys.forPath(id.getPath());
                if (!crafting.isEmpty()) return crafting;
                switch (id.getPath()) {
                    case "smelting", "blasting", "smoking", "campfire_cooking" -> {
                        return List.of(DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK),
                                DiscoveredRecipeKey.required("ingredient", RecipeFieldKind.INGREDIENT),
                                DiscoveredRecipeKey.optional("experience", RecipeFieldKind.NUMBER),
                                DiscoveredRecipeKey.optional("cookingtime", RecipeFieldKind.INT));
                    }
                    case "stonecutting" -> {
                        return List.of(DiscoveredRecipeKey.required("result", RecipeFieldKind.ITEM_STACK),
                                DiscoveredRecipeKey.required("ingredient", RecipeFieldKind.INGREDIENT));
                    }
                }
            }

            // Probe uses the namespace and path in generated builder class names.
            if (!SIMPLE_NAME.matcher(id.getNamespace()).matches() || !SIMPLE_NAME.matcher(id.getPath()).matches()) {
                return List.of();
            }
            // MapCodec exposes wire names, but neither their types nor their requiredness.
            // Keep values as JSON and let the recipe serializer validate the final object.
            var names = new LinkedHashSet<String>();
            try (var stream = codec.get().keys(JsonOps.INSTANCE)) {
                var iterator = stream.iterator();
                while (iterator.hasNext()) {
                    JsonElement key = iterator.next();
                    if (!key.isJsonPrimitive() || !key.getAsJsonPrimitive().isString()) return List.of();
                    String name = key.getAsString();
                    // Fields are also JSON paths. Never turn a literal dotted key into a nested object.
                    if (name.equals("type") || !SIMPLE_NAME.matcher(name).matches()) return List.of();
                    names.add(name);
                }
            }
            return names.stream().map(name -> DiscoveredRecipeKey.optional(name, RecipeFieldKind.JSON)).toList();
        } catch (RuntimeException | LinkageError failure) {
            NekoJS.LOGGER.debug("[NEKO-5005] Skipped automatic recipe schema for serializer {}", id, failure);
            return List.of();
        }
    }
}
