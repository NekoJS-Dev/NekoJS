package com.tkisor.nekojs.api.recipe.definition;

import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeTypes;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.RecipeNamespaceCatalogEntry;
import com.tkisor.nekojs.api.catalog.RecipeSchemaTypeEntry;
import com.tkisor.nekojs.probe.backend.typescript.RecipeEventDeclarationGenerator;
import com.tkisor.nekojs.probe.types.TypeAliasRegistry;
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
        var keys = MinecraftRecipeSchemaScanner.keysFor(id, () -> Mill.CODEC);
        assertEquals(List.of(DiscoveredRecipeKey.required("feedstock", RecipeFieldKind.STRING),
                DiscoveredRecipeKey.required("result", RecipeFieldKind.STRING),
                DiscoveredRecipeKey.optional("cost", RecipeFieldKind.INT)), keys);
        var schema = MinecraftRecipeSchemaScanner.definitions(
                DiscoveredRecipeTypes.of(Map.of(id.toString(), keys))).get("example", "smelting");
        assertEquals(List.of(List.of("result", "feedstock", "cost"), List.of("result", "feedstock")),
                schema.constructors());
        assertEquals(RecipeFieldRole.OUTPUT, schema.fields().get("result").role());
        assertTrue(schema.fields().values().stream().allMatch(field -> field.defaultValue() == null));
        var shortRecipe = JsonParser.parseString("""
                {"feedstock":"grain","result":"flour"}
                """);
        assertEquals(new Mill("grain", "flour", 10), Mill.CODEC.codec().parse(JsonOps.INSTANCE, shortRecipe).getOrThrow());
    }

    @Test
    void probeGeneratesTypedPositionalArgumentsAndAChainableSetterFromTheRecord() {
        var keys = MinecraftRecipeSchemaScanner.keysFor(Identifier.fromNamespaceAndPath("example", "mill"), () -> Mill.CODEC);
        var schema = MinecraftRecipeSchemaScanner.definitions(
                DiscoveredRecipeTypes.of(Map.of("example:mill", keys))).get("example", "mill");
        var entry = new RecipeNamespaceCatalogEntry("example", null, List.of("mill"), true,
                List.of(), List.of(), List.of(RecipeSchemaTypeEntry.from(schema)));
        String declarations = new RecipeEventDeclarationGenerator(new TypeAliasRegistry())
                .generate(List.of(entry), ScriptType.SERVER);
        assertTrue(declarations.contains("mill(result: string, feedstock: string, cost?: number)"), declarations);
        assertTrue(declarations.contains("cost(cost: number): this;"), declarations);
    }

    @Test
    void cookingHasShortAndFullConstructorsWithOutputFirst() {
        var durations = Map.of("smelting", 200, "blasting", 100, "smoking", 100, "campfire_cooking", 600);
        for (String path : durations.keySet()) {
            var id = Identifier.fromNamespaceAndPath("minecraft", path);
            var keys = MinecraftRecipeSchemaScanner.keysFor(id, () -> fail("Vanilla contracts are explicit"));
            var schema = MinecraftRecipeSchemaScanner.definitions(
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
        assertTrue(MinecraftRecipeSchemaScanner.keysFor(id, () -> MapCodec.unit("constant")).isEmpty());
        assertTrue(MinecraftRecipeSchemaScanner.keysFor(id, () -> Codec.INT.fieldOf("nested.cost")).isEmpty());
        assertTrue(MinecraftRecipeSchemaScanner.keysFor(id, () -> Codec.STRING.fieldOf("type")).isEmpty());
        assertTrue(MinecraftRecipeSchemaScanner.keysFor(id, () -> {
            throw new IllegalStateException("Codec unavailable");
        }).isEmpty());
        assertEquals(List.of(DiscoveredRecipeKey.required("fluid", RecipeFieldKind.STRING)),
                MinecraftRecipeSchemaScanner.keysFor(id, () -> Codec.STRING.fieldOf("fluid")));
    }
}
