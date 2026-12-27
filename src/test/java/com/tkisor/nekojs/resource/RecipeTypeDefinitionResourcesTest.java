package com.tkisor.nekojs.resource;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.bindings.RecipeSchemaBinding;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecipeTypeDefinitionResourcesTest {
    @AfterEach
    void reset() {
        ScriptPackDataManager.reset();
    }

    @Test
    void discoversDistinctSerializerPathsAndDropsStaleEntriesOnReloadAndStop() {
        var binding = new RecipeSchemaBinding();
        RecipeTypeDefinitionResources.publishJsonTypes(JsonParser.parseString("""
                [
                  {"type":"example:smelter"}, {"type":"example:alloy_press"}, {"type":"example:smelter"},
                  {"type":"crafting_shaped"}, {"type":"example:"}, {"type":"Example:BAD"},
                  {"type":3}, {"type":false}, {"type":[]}, {}, null, "bad"
                ]
                """).getAsJsonArray());
        assertEquals(List.of("alloy_press", "smelter"), binding.jsonTypes("example"));
        assertEquals(List.of("crafting_shaped"), binding.jsonTypes("minecraft"));
        assertTrue(binding.jsonTypes("unknown").isEmpty());

        RecipeTypeDefinitionResources.publishJsonTypes(List.of(JsonParser.parseString("""
                {"type":"other:crusher"}
                """)));
        assertTrue(binding.jsonTypes("example").isEmpty());
        assertEquals(List.of("crusher"), binding.jsonTypes("other"));
        ScriptPackDataManager.reset();
        assertTrue(binding.jsonTypes("other").isEmpty());
    }
}
