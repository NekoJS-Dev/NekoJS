package com.tkisor.nekojs.api.recipe.definition;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.recipe.RecipeFieldRoles;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecipeTypeDefinitionJsonLoaderTest {

    private static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    @Test
    void parsesFullSchemaWithIdPrefixAndCamelCaseFallback() {
        RecipeTypeDefinition camel = RecipeTypeDefinitionJsonLoader.parse("coolmod", "crusher", obj("""
                {
                  "type": "coolmod:crushing",
                  "idPrefix": "cool_crush",
                  "fields": {
                    "result": { "path": "output_stack", "kind": "item_stack", "role": "output" },
                    "input": { "path": "feedstock", "kind": "ingredient", "role": "input" },
                    "time": { "kind": "int", "optional": true, "default": 120 },
                    "flags": { "kind": "string", "array": true, "optional": true }
                  },
                  "constructors": [["result", "input"], ["result", "input", "time"]],
                  "unique": ["result", "input"]
                }
                """));

        assertEquals("coolmod", camel.namespace());
        assertEquals("crusher", camel.name());
        assertEquals("coolmod:crushing", camel.type());
        assertEquals("cool_crush", camel.prefix());
        assertEquals(List.of(List.of("result", "input"), List.of("result", "input", "time")), camel.constructors());
        assertEquals(List.of("result", "input"), camel.unique());
        assertEquals("output_stack", camel.fields().get("result").path());
        assertEquals(RecipeFieldRole.OUTPUT, camel.fields().get("result").role());
        assertEquals("feedstock", camel.fields().get("input").path());
        assertEquals(RecipeFieldRole.INPUT, camel.fields().get("input").role());
        assertEquals(RecipeFieldKind.INT, camel.fields().get("time").kind());
        assertTrue(camel.fields().get("time").optional());
        assertEquals(120, camel.fields().get("time").defaultValue().getAsInt());
        assertTrue(camel.fields().get("flags").array());

        RecipeTypeDefinition snakeWins = RecipeTypeDefinitionJsonLoader.parse("coolmod", "crusher", obj("""
                {
                  "id_prefix": "snake_prefix",
                  "idPrefix": "camel_prefix",
                  "fields": {
                    "input": { "kind": "string" }
                  }
                }
                """));
        assertEquals("snake_prefix", snakeWins.prefix());
        assertEquals("coolmod:crusher", snakeWins.type());
        assertEquals(List.of(List.of("input")), snakeWins.constructors());
    }

    @Test
    void inferredRolesDistinguishPrefixesFromExactKeys() {
        var fields = RecipeTypeDefinitionJsonLoader.parse("test", "roles", obj("""
                {"fields":{"result_bonus":{}, "ingredients2":{}, "output_extra":{}, "Input":{}}}
                """)).fields();
        assertEquals(RecipeFieldRole.OUTPUT, fields.get("result_bonus").role());
        assertEquals(RecipeFieldRole.INPUT, fields.get("ingredients2").role());
        assertEquals(RecipeFieldRole.OTHER, fields.get("output_extra").role());
        assertEquals(RecipeFieldRole.OTHER, fields.get("Input").role());
        assertEquals(RecipeFieldRole.OTHER, RecipeFieldRoles.roleOfName(null));
    }

    @Test
    void plainJsonConstructorsRequireDistinctFieldsAndDistinctArities() {
        String schema = """
                {"fields":{"a":{"optional":true},"b":{"optional":true}},"constructors":%s}
                """;
        for (String invalid : List.of("[[\"a\",\"a\"]]", "[[\"a\"],[\"b\"]]", "[[\"b\"],[\"a\"]]", "[[],[]]")) {
            var failure = assertThrows(IllegalArgumentException.class, () ->
                    RecipeTypeDefinitionJsonLoader.parse("test", "press", obj(schema.formatted(invalid))));
            assertTrue(failure.getMessage().contains("NEKO-5210"), invalid);
        }
        var valid = RecipeTypeDefinitionJsonLoader.parse("test", "press",
                obj(schema.formatted("[[\"a\"],[\"a\",\"b\"]]")));
        assertEquals(List.of(List.of("a"), List.of("a", "b")), valid.constructors());
    }

    @Test
    void parseTypeIdValidatesNamespaceAndName() {
        var parsed = RecipeTypeDefinitionJsonLoader.parseTypeId("coolmod:crusher");
        assertEquals("coolmod", parsed.namespace());
        assertEquals("crusher", parsed.name());

        for (String bad : new String[]{null, "", "   ", "nocolon", ":crusher", "coolmod:", "a:b:c", "cool mod:crusher", "coolmod:crush er"}) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> RecipeTypeDefinitionJsonLoader.parseTypeId(bad), "expected rejection for: " + bad);
            assertTrue(ex.getMessage().contains("[NEKO-5210]"), ex.getMessage());
        }
    }

    @Test
    void rejectsMalformedSchemaDefinitionsWithNeko5210() {
        List<JsonObject> invalidDefinitions = List.of(
                obj("{}"),
                obj("{\"fields\": {}}"),
                obj("{\"fields\": []}"),
                obj("{\"fields\": \"not-an-object\"}"),
                obj("{\"fields\": {\"\": {\"kind\": \"string\"}}}"),
                obj("{\"fields\": {\"a\": \"not-an-object\"}}"),
                obj("{\"type\": 123, \"fields\": {\"a\": {\"kind\": \"string\"}}}"),
                obj("{\"type\": \"  \", \"fields\": {\"a\": {\"kind\": \"string\"}}}"),
                obj("{\"id_prefix\": 42, \"fields\": {\"a\": {\"kind\": \"string\"}}}"),
                obj("{\"idPrefix\": \"\", \"fields\": {\"a\": {\"kind\": \"string\"}}}"),
                obj("{\"fields\": {\"a\": {\"path\": \"\", \"kind\": \"string\"}}}"),
                obj("{\"fields\": {\"a\": {\"kind\": \"unknown_kind\"}}}"),
                obj("{\"fields\": {\"a\": {\"kind\": 123}}}"),
                obj("{\"fields\": {\"a\": {\"array\": \"yes\"}}}"),
                obj("{\"fields\": {\"a\": {\"optional\": 1}}}"),
                obj("{\"fields\": {\"a\": {\"role\": \"bogus\"}}}"),
                obj("{\"fields\": {\"a\": {\"role\": 5}}}"),
                obj("{\"fields\": {\"a\": {\"kind\": \"string\"}}, \"constructors\": \"bad\"}"),
                obj("{\"fields\": {\"a\": {\"kind\": \"string\"}}, \"constructors\": [\"a\"]}"),
                obj("{\"fields\": {\"a\": {\"kind\": \"string\"}}, \"constructors\": [[123]]}"),
                obj("{\"fields\": {\"a\": {\"kind\": \"string\"}}, \"constructors\": [[\"missing\"]]}"),
                obj("{\"fields\": {\"a\": {\"kind\": \"string\"}}, \"unique\": \"a\"}"),
                obj("{\"fields\": {\"a\": {\"kind\": \"string\"}}, \"unique\": [123]}")
        );

        for (JsonObject bad : invalidDefinitions) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> RecipeTypeDefinitionJsonLoader.parse("coolmod", "crusher", bad),
                    "expected rejection for: " + bad);
            assertTrue(ex.getMessage().contains("[NEKO-5210]"), ex.getMessage());
        }

        IllegalArgumentException nullJson = assertThrows(IllegalArgumentException.class,
                () -> RecipeTypeDefinitionJsonLoader.parse("coolmod", "crusher", null));
        assertTrue(nullJson.getMessage().contains("[NEKO-5210]"), nullJson.getMessage());

        IllegalArgumentException badNs = assertThrows(IllegalArgumentException.class,
                () -> RecipeTypeDefinitionJsonLoader.parse("bad:ns", "crusher", obj("{\"fields\":{\"a\":{}}}")));
        assertTrue(badNs.getMessage().contains("[NEKO-5210]"), badNs.getMessage());
    }
}
