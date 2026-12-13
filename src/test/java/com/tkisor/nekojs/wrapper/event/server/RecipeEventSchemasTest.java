package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionJsonLoader;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionStorage;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RecipeEventSchemasTest {

    @Test
    void directNameWinsAndOverwrittenAliasesLeaveTheSerializerIndex() {
        var first = RecipeTypeDefinitionJsonLoader.parse("data", "first", schema("mod:cut", "first"));
        var base = RecipeTypeDefinitionRegistry.builder().add(first).build();
        RecipeEventSchemas schemas = new RecipeEventSchemas(base);
        JsonObject cut = recipe("mod:cut");
        schemas.register("script", "second", schema("mod:cut", "second"));
        assertEquals(inputKeys("first"), schemas.inputKeysFor(cut));
        var old = schemas.current();

        schemas.register("data", "first", schema("mod:split", "moved"));
        assertSame(first, old.get("data", "first"));
        assertEquals(inputKeys("second"), schemas.inputKeysFor(cut));
        assertEquals(inputKeys("moved"), schemas.inputKeysFor(recipe("mod:split")));

        schemas.register("mod", "cut", schema("mod:other", "direct"));
        assertEquals(inputKeys("direct"), schemas.inputKeysFor(cut));
        assertEquals(Set.of("result", "results", "output", "outputs", "product", "leaf"),
                schemas.outputKeysFor(cut));
        assertEquals(inputKeys("first"), new RecipeEventSchemas(base).inputKeysFor(cut));
    }

    @Test
    void invalidRegistrationPreservesBothSnapshotsAndTheActiveDraft() {
        RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeEventSchemas schemas = new RecipeEventSchemas(null);
            schemas.register("mod", "press", schema("mod:pressing", "source"));
            var current = schemas.current();
            var script = schemas.script();
            JsonObject invalid = schema("mod:bad", "invalid");
            invalid.getAsJsonObject("fields").getAsJsonObject("invalid").addProperty("role", "typo");
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> schemas.register("mod", "press", invalid));
            assertTrue(error.getMessage().contains("[NEKO-5210]"));
            assertSame(current, schemas.current());
            assertSame(script, schemas.script());
            assertSame(script.get("mod", "press"), RecipeTypeDefinitionStorage.current().get("mod", "press"));
            assertEquals(inputKeys("source"), schemas.inputKeysFor(recipe("mod:pressing")));
            return null;
        });
    }

    private static Set<String> inputKeys(String field) {
        return Set.of("ingredient", "ingredients", "input", "inputs", "key", field);
    }

    private static JsonObject recipe(String type) {
        JsonObject json = new JsonObject();
        json.addProperty("type", type);
        return json;
    }

    private static JsonObject schema(String type, String field) {
        return JsonParser.parseString("""
                {"type":"%s","fields":{"%s":{"role":"input"},"product":{"path":"nested.leaf","role":"output"}}}
                """.formatted(type, field)).getAsJsonObject();
    }
}
