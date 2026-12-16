package com.tkisor.nekojs.api.recipe.definition;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeTypes;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FabricRecipeSchemaScannerTest {
    private record Mill(String material, String output, int cost) {
        static final MapCodec<Mill> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.STRING.fieldOf("feedstock").forGetter(Mill::material),
                Codec.STRING.fieldOf("result").forGetter(Mill::output),
                Codec.INT.optionalFieldOf("cost", 10).forGetter(Mill::cost)
        ).apply(instance, Mill::new));
    }

    @Test
    void moddedSerializerUsesWireKeysEvenWhenItsPathMatchesVanilla() {
        var id = Identifier.fromNamespaceAndPath("example", "smelting");
        var keys = FabricRecipeSchemaScanner.keysFor(id, () -> Mill.CODEC);
        assertEquals(List.of("feedstock", "result", "cost"), keys.stream().map(DiscoveredRecipeKey::name).toList());
        assertTrue(keys.stream().allMatch(key -> key.kind() == RecipeFieldKind.JSON && key.optional()));
        var schema = FabricRecipeSchemaScanner.definitions(
                DiscoveredRecipeTypes.of(Map.of(id.toString(), keys))).get("example", "smelting");
        assertEquals(List.of(List.of("result", "feedstock", "cost")), schema.constructors());
        assertEquals(RecipeFieldRole.OUTPUT, schema.fields().get("result").role());
        assertTrue(schema.fields().values().stream().allMatch(field -> field.defaultValue() == null));
    }

    @Test
    void cookingHasShortAndFullConstructorsWithOutputFirst() {
        var durations = Map.of("smelting", 200, "blasting", 100, "smoking", 100, "campfire_cooking", 600);
        for (String path : durations.keySet()) {
            var id = Identifier.fromNamespaceAndPath("minecraft", path);
            var keys = FabricRecipeSchemaScanner.keysFor(id, () -> fail("Vanilla contracts are explicit"));
            var schema = FabricRecipeSchemaScanner.definitions(
                    DiscoveredRecipeTypes.of(Map.of(id.toString(), keys))).get("minecraft", path);
            assertEquals(List.of(List.of("result", "ingredient", "experience", "cookingtime"),
                    List.of("result", "ingredient")), schema.constructors());
            assertEquals(durations.get(path).intValue(), schema.fields().get("cookingtime").defaultValue().getAsInt());
            assertEquals(0.1F, schema.fields().get("experience").defaultValue().getAsFloat());
            assertEquals(RecipeFieldKind.ITEM_STACK, schema.fields().get("result").kind());
            assertEquals(RecipeFieldKind.INGREDIENT, schema.fields().get("ingredient").kind());
        }
    }

    @Test
    void opaqueUnsafeOrFailingCodecsLeaveRawJsonAvailable() {
        var id = Identifier.fromNamespaceAndPath("example", "press");
        assertTrue(FabricRecipeSchemaScanner.keysFor(id, () -> MapCodec.unit("constant")).isEmpty());
        assertTrue(FabricRecipeSchemaScanner.keysFor(id, () -> Codec.INT.fieldOf("nested.cost")).isEmpty());
        assertTrue(FabricRecipeSchemaScanner.keysFor(id, () -> Codec.STRING.fieldOf("type")).isEmpty());
        assertTrue(FabricRecipeSchemaScanner.keysFor(id, () -> {
            throw new IllegalStateException("Codec unavailable");
        }).isEmpty());
        assertEquals(List.of("fluid"), FabricRecipeSchemaScanner.keysFor(id, () -> Codec.STRING.fieldOf("fluid"))
                .stream().map(DiscoveredRecipeKey::name).toList());
    }
}
