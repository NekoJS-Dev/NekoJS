package com.tkisor.nekojs.bindings.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.api.recipe.RecipeFilter;
import com.tkisor.nekojs.testfixture.NativeLoadingServicesTestFixture;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.neoforged.neoforge.common.conditions.ConditionalOps;
import net.neoforged.neoforge.common.conditions.ICondition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("native-recipe-probe")
class LegacyRecipeSourcesTest {
    private static final ResourceLocation BROKEN = ResourceLocation.parse("test:broken");
    private static final ResourceLocation SWORD = ResourceLocation.parse("minecraft:netherite_sword_smithing");
    private static RegistryAccess registries;
    private static ConditionalOps<JsonElement> ops;

    @BeforeAll
    static void bootstrap() {
        NativeLoadingServicesTestFixture.initialize();
        assertTrue(VanillaRegistryProbe.registryMetadataAvailable(), () -> String.valueOf(VanillaRegistryProbe.metadataFailure()));
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        ops = new ConditionalOps<>(registries.createSerializationContext(JsonOps.INSTANCE), ICondition.IContext.EMPTY);
    }

    @Test
    void rawFiltersCanRemoveAnUndecodableRecipeBeforeFinalDecode() throws IOException {
        JsonElement broken = JsonParser.parseString("""
                {"type":"test:missing_serializer","neoforge:conditions":[]}
                """);
        assertTrue(Recipe.CONDITIONAL_CODEC.parse(ops, broken).isError());
        var sources = new LegacyRecipeSources();
        sources.capture(Map.of(BROKEN, broken, SWORD, vanilla(SWORD),
                ResourceLocation.parse("test:_metadata"), broken,
                ResourceLocation.parse("test:disabled"), JsonParser.parseString("""
                    {"type":"test:missing_serializer","neoforge:conditions":[{"type":"test:missing_condition"}]}
                    """)), Set.of(SWORD), ops);

        var event = new RecipeEventJS(sources.recipes(), registries);
        assertEquals(Set.of(BROKEN.toString(), SWORD.toString()), event.ids());
        var byId = new RecipeFilter.ById(BROKEN.toString());
        assertEquals(1, event.count(byId));
        assertEquals(0, event.count(new RecipeFilter.And(List.of(byId, new RecipeFilter.ByGroup("demo")))));
        assertEquals(1, event.count(new RecipeFilter.Or(List.of(new RecipeFilter.ByGroup("demo"), byId))));
        event.remove(byId);
        assertEquals(Set.of(SWORD.toString()), event.ids());

        var replay = new RecipeEventJS(sources.recipes(), registries);
        assertTrue(replay.exists(byId), "Script edits must not mutate the next replay's source");
        sources.prepareForDecode(replay);
        assertEquals(Set.of(SWORD.toString()), replay.ids());
        assertTrue(Recipe.CODEC.parse(ops, replay.getFinalJsons().get(SWORD)).isSuccess());
    }

    @Test
    void repairsAndInvalidScriptChangesRemainSubjectToFinalValidation() throws IOException {
        var sources = new LegacyRecipeSources();
        sources.capture(Map.of(BROKEN, JsonParser.parseString("{}"), SWORD, vanilla(SWORD)), Set.of(SWORD), ops);
        var event = new RecipeEventJS(sources.recipes(), registries);
        event.setJson(BROKEN.toString(), vanilla(SWORD).toString());
        event.setJson(SWORD.toString(), "{}");
        event.setJson("test:added", "{}");
        sources.prepareForDecode(event);
        assertEquals(Set.of(BROKEN.toString(), SWORD.toString(), "test:added"), event.ids());
        assertTrue(Recipe.CODEC.parse(ops, event.getFinalJsons().get(BROKEN)).isSuccess());
        assertTrue(Recipe.CODEC.parse(ops, event.getFinalJsons().get(SWORD)).isError());
        assertTrue(Recipe.CODEC.parse(ops, event.getFinalJsons().get(ResourceLocation.parse("test:added"))).isError());

        var changed = new RecipeEventJS(sources.recipes(), registries);
        changed.getFinalJsons().get(BROKEN).getAsJsonObject().addProperty("type", "test:still_invalid");
        sources.prepareForDecode(changed);
        assertTrue(changed.exists(BROKEN.toString()), "An invalid edit must still fail validation");
    }

    @Test
    void conditionalWrappersExposeTheirRecipeToFiltersAndTheFinalDecoder() throws IOException {
        var wrapped = new JsonObject();
        wrapped.add(ConditionalOps.DEFAULT_CONDITIONS_KEY, JsonParser.parseString("[]"));
        wrapped.add(ConditionalOps.CONDITIONAL_VALUE_KEY, vanilla(SWORD));
        assertTrue(Recipe.CONDITIONAL_CODEC.parse(ops, wrapped).getOrThrow().isPresent());
        var sources = new LegacyRecipeSources();
        sources.capture(Map.of(SWORD, wrapped), Set.of(SWORD), ops);
        var event = new RecipeEventJS(sources.recipes(), registries);
        assertEquals(1, event.count(new RecipeFilter.ByOutput("minecraft:netherite_sword")));
        event.setJson("test:added", wrapped.toString());
        sources.prepareForDecode(event);
        assertEquals(2, event.count(new RecipeFilter.ByOutput("minecraft:netherite_sword")));
        assertTrue(wrapped.has(ConditionalOps.CONDITIONAL_VALUE_KEY));
    }

    @Test
    void malformedScriptConditionsFailValidationWithTheRecipeId() throws IOException {
        var sources = new LegacyRecipeSources();
        sources.capture(Map.of(SWORD, vanilla(SWORD)), Set.of(SWORD), ops);
        var event = new RecipeEventJS(sources.recipes(), registries);
        event.getFinalJsons().get(SWORD).getAsJsonObject().add(ConditionalOps.DEFAULT_CONDITIONS_KEY,
                JsonParser.parseString("[{\"type\":\"test:unknown\"}]"));
        var error = assertThrows(JsonParseException.class, () -> sources.prepareForDecode(event));
        assertTrue(error.getMessage().contains(SWORD.toString()));
    }

    @Test
    void smithingTransformsMatchTheirFixedOutputButTrimsDoNotMatchPreviewArmor() throws IOException {
        var trim = ResourceLocation.parse("minecraft:coast_armor_trim_smithing_template_smithing_trim");
        var event = new RecipeEventJS(Map.of(SWORD, vanilla(SWORD), trim, vanilla(trim)), registries);
        for (String input : List.of("minecraft:netherite_upgrade_smithing_template",
                "minecraft:diamond_sword", "minecraft:netherite_ingot")) {
            assertEquals(1, event.count(new RecipeFilter.And(List.of(
                    new RecipeFilter.ById(SWORD.toString()), new RecipeFilter.ByInput(input)))), input);
        }
        assertEquals(1, event.count(new RecipeFilter.ByInput("minecraft:coast_armor_trim_smithing_template")));
        var trimRecipe = Recipe.CODEC.parse(ops, event.getFinalJsons().get(trim)).getOrThrow();
        assertTrue(RecipeEventJS.getRecipeOutputStack(trimRecipe, registries).isEmpty());
        event.remove(new RecipeFilter.ByOutput("minecraft:iron_chestplate"));
        assertEquals(2, event.count());
        event.remove(new RecipeFilter.ByOutput("minecraft:netherite_sword"));
        assertEquals(Set.of(trim.toString()), event.ids());
    }

    private static JsonElement vanilla(ResourceLocation id) throws IOException {
        try (var stream = LegacyRecipeSourcesTest.class.getResourceAsStream("/data/minecraft/recipe/" + id.getPath() + ".json")) {
            assertNotNull(stream, "Expected vanilla recipe " + id);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
    }
}
