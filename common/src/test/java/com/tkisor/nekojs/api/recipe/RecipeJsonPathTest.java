package com.tkisor.nekojs.api.recipe;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecipeJsonPathTest {
    @Test
    void quotedDigitsRemainKeysWhenIntermediateContainersAreMissing() {
        var root = new JsonObject();
        RecipeJsonPath.set(root, "meta['02']", new JsonPrimitive(33));
        RecipeJsonPath.set(root, "meta[\"2\"]", new JsonPrimitive(44));
        RecipeJsonPath.set(root, "slots[2]['01']['slot.2']", new JsonPrimitive(55));
        assertEquals(JsonParser.parseString("""
                {"meta":{"02":33,"2":44},"slots":[{},{},{"01":{"slot.2":55}}]}
                """), root);
        RecipeJsonPath.remove(root, "meta['02']");
        assertEquals(44, root.getAsJsonObject("meta").get("2").getAsInt());
        assertThrows(IllegalArgumentException.class, () -> RecipeJsonPath.set(root, "slots['02']", new JsonPrimitive(1)));
        assertTrue(RecipeJsonPath.replaceIfPresent(root, "slots[2]['01']['slot.2']", value -> new JsonPrimitive(66)));
        assertFalse(RecipeJsonPath.replaceIfPresent(root, "slots[3]['01']", value -> fail("Do not create missing fields")));
        assertEquals(JsonParser.parseString("""
                {"meta":{"2":44},"slots":[{},{},{"01":{"slot.2":66}}]}
                """), root);
    }
}
