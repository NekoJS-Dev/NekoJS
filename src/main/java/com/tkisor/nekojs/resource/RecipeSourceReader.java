//? if >=26 {
package com.tkisor.nekojs.resource;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.tkisor.nekojs.NekoJS;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;

/// Reads the unmodified data pack source. Only a syntax error skipped by the
/// native loader can be omitted. I/O failures and invalid script edits still fail replay.
public final class RecipeSourceReader {
    private RecipeSourceReader() {}

    public static @Nullable JsonElement read(Identifier id, Resource resource) throws IOException {
        try (var reader = resource.openAsReader()) {
            //? if fabric && <26.3 {
            /*return net.minecraft.util.StrictJsonParser.parse(reader);
            *///?} else {
            return JsonParser.parseReader(reader);
            //?}
        //? if <26.3 {
        } catch (JsonSyntaxException malformed) {
            NekoJS.LOGGER.warn("[NEKO-5009] Skipped malformed data pack recipe JSON '{}'", id, malformed);
            return null;
        //?}
        }
    }
}
//?}
