//? if neoforge {
package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/// Generated IDs must skip both datapack recipes and explicit IDs written during this event.
class RecipeEventJSGeneratedIdTest {

    private static String suffixFor(String prefix, int counter) {
        String base = prefix + "_" + counter;
        return UUID.nameUUIDFromBytes(base.getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 8);
    }

    @Test
    void normalRunReturnsDeterministicFirstId() {
        RecipeEventJS event = new RecipeEventJS(Map.of(), null);

        String expected = "nekojs:custom_" + suffixFor("custom", 0);

        assertEquals(expected, event.generateRecipeId("custom").toString());
    }

    @Test
    void generatedIdSkipsExplicitRecipesAddedDuringTheEvent() {
        RecipeEventJS event = new RecipeEventJS(Map.of(), null);
        String candidate = "nekojs:custom_" + suffixFor("custom", 0);
        event.setJson(candidate, "{\"type\":\"pack:first\"}");
        event.setJson(candidate + "_1", "{\"type\":\"pack:second\"}");

        assertEquals(candidate + "_2", event.generateRecipeId("custom").toString());
        assertEquals("{\"type\":\"pack:first\"}", event.getJson(candidate));
        assertEquals("{\"type\":\"pack:second\"}", event.getJson(candidate + "_1"));
    }

    @Test
    void generatedIdDoesNotSilentlyOverwriteSeededDatapackId() {
        Identifier seededId = Identifier.fromNamespaceAndPath("nekojs", "custom_" + suffixFor("custom", 0));
        JsonObject seededRecipe = new JsonObject();
        seededRecipe.addProperty("type", "minecraft:crafting_shapeless");
        RecipeEventJS event = new RecipeEventJS(Map.of(seededId, seededRecipe), null);

        Identifier generatedId = event.generateRecipeId("custom");
        assertNotNull(generatedId);
        assertNotEquals(seededId, generatedId,
                "generateRecipeId must not return an id already present in the wrapped JSON map");
        assertEquals(seededRecipe, event.getFinalJsons().get(seededId),
                "the seeded datapack recipe must remain unchanged");
    }
}
//?}
