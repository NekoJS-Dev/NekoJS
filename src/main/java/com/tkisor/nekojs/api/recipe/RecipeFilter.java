// Version differences live in version-neutral static helpers of RecipeEventJS (the two-argument
// overload of getRecipeOutputId, recipeHolderId, recipeGroup, ingredientMatches), so this file has
// no version guards.
package com.tkisor.nekojs.api.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.jetbrains.annotations.Nullable;
import java.util.List;

/**
 * Filter for querying/removing recipes. Supports nested logical combinators.
 *
 * <h2>JS usage</h2>
 * <pre>
 * { mod: "minecraft" }                          — match by mod ID
 * { type: "minecraft:crafting_shaped" }         — match by serializer ID
 * { output: "minecraft:stick" }                 — match by output item
 * { input: "#minecraft:planks" }                — match by input ingredient
 * { and: [{mod:"minecraft"}, {output:"stick"}] }— logical AND
 * { or: [...] }                                  — logical OR
 * { not: {...} }                                 — logical NOT
 * { idStartsWith: "minecraft:chest" }           — ID prefix match
 * </pre>
 *
 * <p>Filters are created from JS objects by {@link RecipeFilterAdapter}.
 */
public interface RecipeFilter {

    boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries);

    /**
     * Evaluates this filter directly from the recipe id and raw JSON when possible, avoiding
     * {@code Recipe.CODEC} parsing. Returns {@code null} when full recipe parsing is required.
     */
    default @Nullable Boolean testRaw(Identifier id, JsonObject json) {
        return null;
    }

    record And(List<RecipeFilter> filters) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            for (RecipeFilter f : filters) if (!f.test(holder, registries)) return false;
            return true;
        }

        @Override
        public @Nullable Boolean testRaw(Identifier id, JsonObject json) {
            boolean needsFullParse = false;
            for (RecipeFilter f : filters) {
                Boolean raw = f.testRaw(id, json);
                if (Boolean.FALSE.equals(raw)) return Boolean.FALSE;
                if (raw == null) needsFullParse = true;
            }
            return needsFullParse ? null : Boolean.TRUE;
        }
    }

    record Or(List<RecipeFilter> filters) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            for (RecipeFilter f : filters) if (f.test(holder, registries)) return true;
            return false;
        }

        @Override
        public @Nullable Boolean testRaw(Identifier id, JsonObject json) {
            boolean needsFullParse = false;
            for (RecipeFilter f : filters) {
                Boolean raw = f.testRaw(id, json);
                if (Boolean.TRUE.equals(raw)) return Boolean.TRUE;
                if (raw == null) needsFullParse = true;
            }
            return needsFullParse ? null : Boolean.FALSE;
        }
    }

    record Not(RecipeFilter filter) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return !filter.test(holder, registries);
        }

        @Override
        public @Nullable Boolean testRaw(Identifier id, JsonObject json) {
            Boolean raw = filter.testRaw(id, json);
            return raw == null ? null : !raw;
        }
    }

    record ByOutput(String rawId, @Nullable TagKey<Item> tagKey, @Nullable Identifier itemID) implements RecipeFilter {
        public ByOutput(String itemOrTag) {
            this(
                    itemOrTag,
                    itemOrTag.startsWith("#") ? TagKey.create(Registries.ITEM, Identifier.parse(itemOrTag.substring(1))) : null,
                    !itemOrTag.startsWith("#") ? Identifier.tryParse(itemOrTag.contains(":") ? itemOrTag : "minecraft:" + itemOrTag) : null
            );
        }

        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            String actualIdStr = RecipeEventJS.getRecipeOutputId(holder.value(), registries);
            if (actualIdStr == null) return false;

            Identifier actualId = Identifier.parse(actualIdStr);
            if (tagKey != null) {
                var itemRegistry = registries.lookupOrThrow(Registries.ITEM);
                var targetHolder = itemRegistry.get(ResourceKey.create(Registries.ITEM, actualId));
                return targetHolder.isPresent() && targetHolder.get().is(tagKey);
            }
            return actualId.equals(itemID);
        }
    }

    record ByInput(String rawId, @Nullable TagKey<Item> tagKey, @Nullable Identifier itemID) implements RecipeFilter {
        public ByInput(String itemOrTag) {
            this(
                    itemOrTag,
                    itemOrTag.startsWith("#") ? TagKey.create(Registries.ITEM, Identifier.parse(itemOrTag.substring(1))) : null,
                    !itemOrTag.startsWith("#") ? Identifier.tryParse(itemOrTag.contains(":") ? itemOrTag : "minecraft:" + itemOrTag) : null
            );
        }

        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            List<Ingredient> ingredients = RecipeEventJS.getIngredients(holder.value());

            for (Ingredient ingredient : ingredients) {
                if (RecipeEventJS.ingredientMatches(ingredient, tagKey, itemID, registries)) return true;
            }
            return false;
        }
    }

    record ByMod(String modId) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return RecipeEventJS.recipeHolderId(holder).getNamespace().equals(modId);
        }

        @Override
        public Boolean testRaw(Identifier id, JsonObject json) {
            return id.getNamespace().equals(modId);
        }
    }

    record ByGroup(String group) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return RecipeEventJS.recipeGroup(holder.value()).equals(group);
        }
        // Custom serializers may derive, default, or ignore raw JSON "group", so inherit testRaw() == null.
    }

    record ById(String recipeId, Identifier target) implements RecipeFilter {
        public ById(String recipeId) {
            this(recipeId, Identifier.tryParse(recipeId.contains(":") ? recipeId : "minecraft:" + recipeId));
        }

        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return target != null && RecipeEventJS.recipeHolderId(holder).equals(target);
        }

        @Override
        public Boolean testRaw(Identifier id, JsonObject json) {
            return target != null && id.equals(target);
        }
    }

    record ByIdStartsWith(String prefix) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return RecipeEventJS.recipeHolderId(holder).toString().startsWith(prefix);
        }

        @Override
        public Boolean testRaw(Identifier id, JsonObject json) {
            return id.toString().startsWith(prefix);
        }
    }

    record ByIdEndsWith(String suffix) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return RecipeEventJS.recipeHolderId(holder).toString().endsWith(suffix);
        }

        @Override
        public Boolean testRaw(Identifier id, JsonObject json) {
            return id.toString().endsWith(suffix);
        }
    }

    record ByIdContains(String text) implements RecipeFilter {
        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return RecipeEventJS.recipeHolderId(holder).toString().contains(text);
        }

        @Override
        public Boolean testRaw(Identifier id, JsonObject json) {
            return id.toString().contains(text);
        }
    }

    /** Matches the serializer identity, distinguishing shaped and shapeless crafting. */
    record ByType(String type) implements RecipeFilter {
        public ByType { type = Identifier.parse(type).toString(); }

        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return type.equals(String.valueOf(BuiltInRegistries.RECIPE_SERIALIZER.getKey(holder.value().getSerializer())));
        }

        @Override
        public @Nullable Boolean testRaw(Identifier id, JsonObject json) {
            if (json == null) return null;
            JsonElement element = json.get("type");
            if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                Identifier parsed = Identifier.tryParse(element.getAsString());
                if (parsed != null) return type.equals(parsed.toString());
            }
            return null;
        }
    }

    /** Explicit native recipe-type matching, separate from serializer-based type filters. */
    record ByRecipeType(String type) implements RecipeFilter {
        public ByRecipeType { type = Identifier.parse(type).toString(); }

        @Override
        public boolean test(RecipeHolder<?> holder, HolderLookup.Provider registries) {
            return type.equals(String.valueOf(BuiltInRegistries.RECIPE_TYPE.getKey(holder.value().getType())));
        }
    }
}
