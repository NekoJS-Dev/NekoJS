package com.tkisor.nekojs.api.recipe.definition;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.list;
import static com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.optional;
import static com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey.required;
import static org.junit.jupiter.api.Assertions.*;

class RecipeCodecIntrospectorTest {
    private record Press(int energy, List<String> labels, boolean enabled, float chance, Optional<List<Integer>> slots) {
        static final MapCodec<Press> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.intRange(0, 1000).fieldOf("power").forGetter(Press::energy),
                Codec.STRING.listOf().fieldOf("labels").forGetter(Press::labels),
                Codec.BOOL.fieldOf("enabled").forGetter(Press::enabled),
                Codec.FLOAT.optionalFieldOf("chance", 1.0F).forGetter(Press::chance),
                Codec.INT.listOf().optionalFieldOf("slots").forGetter(Press::slots)
        ).apply(instance, Press::new));
    }

    @Test
    void followsRecordFieldsInWireOrderIncludingRangesListsAndBothFormsOfOptional() {
        assertEquals(List.of(
                required("power", RecipeFieldKind.INT),
                list(required("labels", RecipeFieldKind.STRING)),
                required("enabled", RecipeFieldKind.BOOLEAN),
                optional("chance", RecipeFieldKind.NUMBER),
                list(optional("slots", RecipeFieldKind.INT))
        ), RecipeCodecIntrospector.inspect(Press.CODEC));
    }

    @Test
    void anOuterFieldDoesNotInheritKeysOrTypesFromNestedOrAlternativeValues() {
        assertEquals(List.of(required("settings", RecipeFieldKind.JSON)),
                RecipeCodecIntrospector.inspect(Press.CODEC.codec().fieldOf("settings")));
        assertEquals(List.of(required("choice", RecipeFieldKind.JSON)),
                RecipeCodecIntrospector.inspect(Codec.either(Codec.INT, Codec.STRING).fieldOf("choice")));
    }

    @Test
    void aMissingValueHandledByTheOuterCodecDoesNotBecomeRequired() {
        var codec = Codec.INT.fieldOf("cost").orElse(9);
        assertEquals(List.of(optional("cost", RecipeFieldKind.JSON)), RecipeCodecIntrospector.inspect(codec));
    }

    @Test
    void incompatibleUsesOfTheSameWireKeyCannotClaimAScalarType() {
        record Conflict(String text, int amount) {}
        MapCodec<Conflict> codec = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.STRING.fieldOf("value").forGetter(Conflict::text),
                Codec.INT.optionalFieldOf("value", 0).forGetter(Conflict::amount)
        ).apply(instance, Conflict::new));
        assertEquals(List.of(optional("value", RecipeFieldKind.JSON)), RecipeCodecIntrospector.inspect(codec));
    }

    @Test
    void aReservedOrUnsafeKeyRejectsTheWholeSignature() {
        record Unsafe(String label, int value) {}
        for (String key : List.of("type", "constructor", "__proto__", "nested.cost", "cost[0]", "1st")) {
            MapCodec<Unsafe> codec = RecordCodecBuilder.mapCodec(instance -> instance.group(
                    Codec.STRING.fieldOf("label").forGetter(Unsafe::label),
                    Codec.INT.fieldOf(key).forGetter(Unsafe::value)
            ).apply(instance, Unsafe::new));
            assertTrue(RecipeCodecIntrospector.inspect(codec).isEmpty(), key);
        }
    }
}
