package com.tkisor.nekojs.core.pack;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Local enablement intent; a saved value does not imply runtime activation. */
public record ScriptPackState(boolean enabled) {

    public static final String FILE_NAME = ".neko_pack.state.json";

    /// Returns null for absent or invalid state. Discovery distinguishes these cases with loadChecked.
    public static ScriptPackState load(Path packDir) {
        try {
            return loadChecked(packDir);
        } catch (IOException | RuntimeException e) {
            NekoJS.LOGGER.warn("[NEKO-1014] Script pack state is unreadable: {}", packDir.resolve(FILE_NAME), e);
            return null;
        }
    }

    /// Only a missing file permits discovery to apply the manifest default.
    static ScriptPackState loadChecked(Path packDir) throws IOException {
        Path file = packDir.resolve(FILE_NAME);
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 65536) {
            throw new IOException("[NEKO-1014] Invalid or oversized script pack state file: " + file);
        }
        try (var reader = new JsonReader(Files.newBufferedReader(file))) {
            reader.beginObject();
            Boolean enabled = null;
            while (reader.hasNext()) {
                if (!reader.nextName().equals("enabled")) {
                    reader.skipValue();
                    continue;
                }
                if (enabled != null || reader.peek() != JsonToken.BOOLEAN) {
                    throw new IOException("[NEKO-1014] Expected a single boolean enabled field: " + file);
                }
                enabled = reader.nextBoolean();
            }
            reader.endObject();
            if (enabled == null || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("[NEKO-1014] Expected one script pack state object with an enabled field: " + file);
            }
            return new ScriptPackState(enabled);
        }
    }

    /** Atomically replaces valid local state, retaining the original on failure. */
    public static boolean save(Path packDir, boolean enabled) {
        Path file = packDir.resolve(FILE_NAME);
        Path temporary = null;
        try {
            // State may not redirect a local operation outside its discovered pack.
            if (!NekoJSPaths.isInside(file, packDir)) {
                throw new IOException("[NEKO-1013] Script pack state path escapes its pack: " + file);
            }
            loadChecked(packDir);
            JsonObject root = new JsonObject();
            root.addProperty("enabled", enabled);
            temporary = Files.createTempFile(packDir, ".neko_pack.state-", ".tmp");
            Files.writeString(temporary, root.toString());
            // Do not fall back to truncating or deleting the previous state.
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException | RuntimeException e) {
            NekoJS.LOGGER.warn("[NEKO-1013] Script pack state update failed; previous state retained: {}", file, e);
            return false;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException e) {
                    NekoJS.LOGGER.warn("[NEKO-1013] Script pack state temporary file cleanup failed: {}", temporary, e);
                }
            }
        }
    }
}
