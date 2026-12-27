package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeJsonReplacementTest {
    @Test
    void schemaPathsIsolateIdenticallyNamedInputAndOutputFields() {
        var schemas = new RecipeEventSchemas(null);
        schemas.register("test", "press", JsonParser.parseString("""
                {"fields":{"feed":{"path":"used.mat","role":"input"},
                           "product":{"path":"dest[1]['slot.2']","role":"output"},
                           "decor":{"path":"display.mat","role":"other"},
                           "result":{"role":"other"}}}
                """));
        var recipe = JsonParser.parseString("""
                {"type":"test:press","used":{"mat":"old"},"display":{"mat":"old"},
                 "dest":[{"slot.2":"old"},{"slot.2":"old"}],"result":"old","feed":"old"}
                """).getAsJsonObject();
        var old = new JsonPrimitive("old");
        var input = RecipeJsonReplacement.input(new JsonPrimitive("input"), old::equals, old::equals, JsonObject::keySet);
        var output = RecipeJsonReplacement.output(new JsonPrimitive("output"), old::equals, JsonObject::keySet);
        assertTrue(input.apply(recipe, schemas.inputKeysFor(recipe)));
        assertTrue(output.apply(recipe, schemas.outputKeysFor(recipe)));
        assertEquals(JsonParser.parseString("""
                {"type":"test:press","used":{"mat":"input"},"display":{"mat":"old"},
                 "dest":[{"slot.2":"old"},{"slot.2":"output"}],"result":"old","feed":"old"}
                """), recipe);
        assertFalse(output.apply(recipe, schemas.outputKeysFor(recipe)));
    }

    @Test
    void unschematizedRecipesStillMatchNestedDefaultKeys() {
        var schemas = new RecipeEventSchemas(null);
        var recipe = JsonParser.parseString("""
                {"type":"test:missing","wrapper":{"result":"old"}}
                """).getAsJsonObject();
        var output = RecipeJsonReplacement.output(new JsonPrimitive("new"), new JsonPrimitive("old")::equals, JsonObject::keySet);
        assertTrue(output.apply(recipe, schemas.outputKeysFor(recipe)));
        assertEquals("new", recipe.getAsJsonObject("wrapper").get("result").getAsString());
    }

    @Test
    void nestedInputsMatchFieldsAndArrayElementsSeparately() {
        JsonObject recipe = JsonParser.parseString("""
                {"outside":"field","entries":[{"slot":["element","field",null,{"a":"field","b":"element"}]}]}
                """).getAsJsonObject();
        var operation = RecipeJsonReplacement.input(new JsonPrimitive("new"),
                new JsonPrimitive("field")::equals, new JsonPrimitive("element")::equals, JsonObject::keySet);

        assertFalse(operation.apply(recipe, Set.of("unused")));
        assertTrue(operation.apply(recipe, Set.of("slot")));
        assertEquals(JsonParser.parseString("""
                {"outside":"field","entries":[{"slot":["new","field",null,{"a":"new","b":"element"}]}]}
                """), recipe);
    }

    @Test
    void matchedOutputsAreCopiedIndependentlyWithoutRevisitingTheirContents() {
        JsonObject recipe = JsonParser.parseString("""
                {"results":[{"item":"old","count":3},{"item":"old"}],"result":{"item":"old","count":5}}
                """).getAsJsonObject();
        JsonObject template = JsonParser.parseString("""
                {"item":"new","nested":{"item":"old"}}
                """).getAsJsonObject();
        var operation = RecipeJsonReplacement.output(template,
                node -> node instanceof JsonObject obj && obj.has("item"), object -> new ArrayList<>(object.keySet()));

        assertTrue(operation.apply(recipe, Set.of("result", "results")));
        JsonArray results = recipe.getAsJsonArray("results");
        JsonObject first = results.get(0).getAsJsonObject();
        assertEquals(3, first.get("count").getAsInt());
        assertEquals(5, recipe.getAsJsonObject("result").get("count").getAsInt());
        assertFalse(template.has("count"));
        assertEquals(template, results.get(1));
        assertNotSame(template, results.get(1));
        assertNotSame(first.get("nested"), results.get(1).getAsJsonObject().get("nested"));
    }

    @Test
    void explicitReplacementCountTakesPrecedence() {
        JsonObject recipe = JsonParser.parseString("""
                {"result":{"item":"old","count":4}}
                """).getAsJsonObject();
        JsonObject template = new JsonObject();
        template.addProperty("count", 2);
        var operation = RecipeJsonReplacement.output(template, node -> true, JsonObject::keySet);
        assertTrue(operation.apply(recipe, Set.of("result")));
        assertEquals(template, recipe.get("result"));
        assertNotSame(template, recipe.get("result"));
    }
}
