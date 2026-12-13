//? if neoforge {
package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Generated recipe IDs must not overwrite existing datapack recipes.
class RecipeEventJSGeneratedIdTest {

    private static String suffixFor(String prefix, int counter) {
        String base = prefix + "_" + counter;
        return UUID.nameUUIDFromBytes(base.getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 8);
    }

    /** Creates a {@code nekojs:<path>} id object for the current platform via reflection. */
    private static Object id(String path) throws Exception {
        RecipeEventJS probe = new RecipeEventJS(new HashMap<>(), null);
        Object sample = probe.generateRecipeId("__probe__");
        return sample.getClass()
                .getMethod("fromNamespaceAndPath", String.class, String.class)
                .invoke(null, "nekojs", path);
    }

    @Test
    void normalRunReturnsDeterministicFirstId() {
        RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null);

        String expected = "nekojs:custom_" + suffixFor("custom", 0);

        assertEquals(expected, event.generateRecipeId("custom").toString());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void generatedIdDoesNotSilentlyOverwriteSeededDatapackId() throws Exception {
        String seededPath = "custom_" + suffixFor("custom", 0);
        Object seededId = id(seededPath);

        Map jsonMap = new HashMap();
        jsonMap.put(seededId, new JsonObject());
        RecipeEventJS event = new RecipeEventJS(jsonMap, null);

        Object generatedId = event.generateRecipeId("custom");

        assertNotEquals(seededId.toString(), generatedId.toString(),
                "generateRecipeId must not return an id already present in the wrapped JSON map");
        assertTrue(event.getFinalJsons().containsKey(seededId),
                "the seeded datapack recipe must remain in the JSON map, not be overwritten");
    }
}
//?}
