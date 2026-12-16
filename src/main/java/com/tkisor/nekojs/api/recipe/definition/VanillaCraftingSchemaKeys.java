package com.tkisor.nekojs.api.recipe.definition;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import graal.graalvm.polyglot.Value;
import java.util.List;
import java.util.Map;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

/// Whole-field codecs shared by the two loaders for vanilla crafting serializers.
final class VanillaCraftingSchemaKeys {
    private VanillaCraftingSchemaKeys() {}

    static List<DiscoveredRecipeKey> forPath(String path) {
        if (path.equals("crafting_shaped")) {
            return List.of(resultKey(),
                    new DiscoveredRecipeKey("pattern", RecipeFieldKind.STRING,
                            false, true, listCodec(RecipeFieldKind.STRING, ApiTypeRef.primitive("string"), AdapterInputShape.string())),
                    new DiscoveredRecipeKey("key", RecipeFieldKind.JSON,
                            false, false, ingredientMapCodec()));
        }
        if (path.equals("crafting_shapeless")) {
            return List.of(resultKey(),
                    new DiscoveredRecipeKey("ingredients", RecipeFieldKind.INGREDIENT,
                            false, true, listCodec(RecipeFieldKind.INGREDIENT, nominal(Ingredient.class), AdapterInputShape.host(Ingredient.class))));
        }
        return List.of();
    }

    private static DiscoveredRecipeKey resultKey() {
        var codec = new RecipeFieldValueCodec(AdapterInputShape.host(ItemStack.class), nominal(ItemStack.class),
                (value, host) -> host.encodeField(RecipeFieldKind.ITEM_STACK, value));
        return new DiscoveredRecipeKey("result", RecipeFieldKind.ITEM_STACK, false, false, codec);
    }

    private static RecipeFieldValueCodec listCodec(RecipeFieldKind kind, ApiTypeRef elementType, AdapterInputShape elementShape) {
        return new RecipeFieldValueCodec(AdapterInputShape.arrayOf(elementShape), nominal(List.class, elementType), (value, host) -> {
            var array = new JsonArray();
            for (long index = 0, size = value.getArraySize(); index < size; index++) {
                array.add(host.encodeField(kind, value.getArrayElement(index)));
            }
            return array;
        });
    }

    private static RecipeFieldValueCodec ingredientMapCodec() {
        // Nominal metadata preserves dynamic key/value types beyond the structural model's fixed slots.
        return new RecipeFieldValueCodec(AdapterInputShape.object(),
                nominal(Map.class, ApiTypeRef.primitive("string"), nominal(Ingredient.class)), (value, host) -> {
            var object = new JsonObject();
            if (value.hasHashEntries()) {
                Value entries = value.getHashEntriesIterator();
                while (entries.hasIteratorNextElement()) {
                    Value entry = entries.getIteratorNextElement();
                    object.add(entry.getArrayElement(0).asString(), host.encodeField(RecipeFieldKind.INGREDIENT, entry.getArrayElement(1)));
                }
            } else {
                for (String key : value.getMemberKeys()) {
                    object.add(key, host.encodeField(RecipeFieldKind.INGREDIENT, value.getMember(key)));
                }
            }
            return object;
        });
    }

    private static ApiTypeRef nominal(Class<?> type, ApiTypeRef... arguments) {
        return ApiTypeRef.symbol(new ApiSymbolId("java", type.getName()), List.of(arguments));
    }
}
