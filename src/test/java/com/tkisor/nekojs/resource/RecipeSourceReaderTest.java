//? if >=26 {
package com.tkisor.nekojs.resource;

import com.google.gson.JsonSyntaxException;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class RecipeSourceReaderTest {
    private static final Identifier ID = Identifier.parse("test:bread");

    @Test
    void skipOnlyTheMalformedSourceOnLoadersThatKeepOtherRecipes() throws IOException {
        var valid = json("{\"type\":\"minecraft:crafting_shapeless\"}");
        var malformed = json("{\"type\":");
        var original = RecipeSourceReader.read(ID, valid);
        assertNotNull(original);
        //? if >=26.3 {
        /*assertThrows(JsonSyntaxException.class, () -> RecipeSourceReader.read(ID, malformed));
        *///?} else {
        assertNull(RecipeSourceReader.read(ID, malformed));
        //?}
        assertEquals(original, RecipeSourceReader.read(ID, valid));
        var unreadable = new Resource(null, () -> { throw new IOException("unavailable"); });
        assertThrows(IOException.class, () -> RecipeSourceReader.read(ID, unreadable));
    }

    private static Resource json(String text) {
        return new Resource(null, () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }
}
//?}
