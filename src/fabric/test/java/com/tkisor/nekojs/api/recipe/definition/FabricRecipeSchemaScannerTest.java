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
        var schema = RecipeSchemaAutoDiscovery.discover(() ->
                DiscoveredRecipeTypes.of(Map.of(id.toString(), keys))).get("example", "smelting");
        assertEquals(List.of(List.of("result", "feedstock", "cost")), schema.constructors());
        assertEquals(RecipeFieldRole.OUTPUT, schema.fields().get("result").role());
    }

    @Test
    void cookingHasShortAndFullConstructorsWithOutputFirst() {
        for (String path : List.of("smelting", "blasting", "smoking", "campfire_cooking")) {
            var id = Identifier.fromNamespaceAndPath("minecraft", path);
            var keys = FabricRecipeSchemaScanner.keysFor(id, () -> fail("Vanilla contracts are explicit"));
            var schema = RecipeSchemaAutoDiscovery.discover(() ->
                    DiscoveredRecipeTypes.of(Map.of(id.toString(), keys))).get("minecraft", path);
            assertEquals(List.of(List.of("result", "ingredient", "experience", "cookingtime"),
                    List.of("result", "ingredient")), schema.constructors());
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
