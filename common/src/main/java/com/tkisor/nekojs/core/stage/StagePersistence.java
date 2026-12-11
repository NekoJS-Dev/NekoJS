package com.tkisor.nekojs.core.stage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.stage.StageJsonCodec.OverlapPolicy;
import com.tkisor.nekojs.core.util.AtomicFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/// JSON persistence codec and atomic file writer for server and per-player stage state under
/// `<worldRoot>/nekojs/stages/server.json` and `<worldRoot>/nekojs/stages/players/<uuid>.json`.
///
/// Reads fail loudly with `IllegalStateException` (`[NEKO-4072]`) on corrupt JSON, unsupported
/// schema versions, or I/O failures so damaged world data is never silently overwritten with
/// empty defaults.
public final class StagePersistence {

    /// Current JSON schema version written and accepted by this persistence layer.
    public static final int SCHEMA_VERSION = 1;

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private StagePersistence() {
    }

    /// Immutable snapshot of persisted permanent and temporary stage entries.
    public record StageData(int schemaVersion, Set<String> permanent, Map<String, Long> temporary) {
        /// Empty stage snapshot used when a target file has not been created yet.
        public static final StageData EMPTY = new StageData(SCHEMA_VERSION, Set.of(), Map.of());

        public StageData {
            permanent = permanent == null || permanent.isEmpty()
                    ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(permanent));
            temporary = temporary == null || temporary.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(temporary));
        }
    }

    /// Resolves `<worldRoot>/nekojs/stages` from a Minecraft world save directory.
    public static Path resolveWorldStageDir(Path worldRoot) {
        Objects.requireNonNull(worldRoot, "worldRoot");
        return worldRoot.resolve("nekojs").resolve("stages");
    }

    /// Resolves `<worldStageDir>/server.json`.
    public static Path serverFile(Path worldStageDir) {
        Objects.requireNonNull(worldStageDir, "worldStageDir");
        return worldStageDir.resolve("server.json");
    }

    /// Resolves `<worldStageDir>/players/<uuid>.json`, rejecting path traversal inputs.
    public static Path playerFile(Path worldStageDir, String playerUuid) {
        Objects.requireNonNull(worldStageDir, "worldStageDir");
        String safeUuid = sanitizePlayerFileKey(playerUuid);
        return worldStageDir.resolve("players").resolve(safeUuid + ".json");
    }

    /// Reads server stage data from `<worldStageDir>/server.json`, or `StageData.EMPTY` if absent.
    public static StageData readServer(Path worldStageDir) {
        return readFile(serverFile(worldStageDir));
    }

    /// Atomically writes server stage data to `<worldStageDir>/server.json`.
    public static void writeServer(Path worldStageDir, Set<String> permanent, Map<String, Long> temporary) {
        writeFile(serverFile(worldStageDir), permanent, temporary);
    }

    /// Reads player stage data from `<worldStageDir>/players/<uuid>.json`, or `StageData.EMPTY` if absent.
    public static StageData readPlayer(Path worldStageDir, String playerUuid) {
        return readFile(playerFile(worldStageDir, playerUuid));
    }

    /// Atomically writes player stage data to `<worldStageDir>/players/<uuid>.json`.
    public static void writePlayer(
            Path worldStageDir,
            String playerUuid,
            Set<String> permanent,
            Map<String, Long> temporary) {
        writeFile(playerFile(worldStageDir, playerUuid), permanent, temporary);
    }

    /// Reads stage data from `path`. Returns `StageData.EMPTY` only when the file does not exist
    /// yet; throws `IllegalStateException` (`[NEKO-4072]`) on corrupt JSON, invalid schema/types,
    /// or I/O errors.
    public static StageData readFile(Path path) {
        Objects.requireNonNull(path, "path");
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return StageData.EMPTY;
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException(
                    "[NEKO-4072] Failed to read stage data from " + path,
                    new IOException("Stage data path is not a regular file: " + path));
        }
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            if (content.isBlank()) {
                throw new JsonParseException("Stage JSON file is empty");
            }
            JsonElement parsed = JsonParser.parseString(content);
            if (!parsed.isJsonObject()) {
                throw new JsonParseException("Expected JSON object at root of stage file");
            }
            return parseObject(parsed.getAsJsonObject());
        } catch (IllegalStateException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("[NEKO-4072]")) {
                throw e;
            }
            throw new IllegalStateException("[NEKO-4072] Failed to read stage data from " + path, e);
        } catch (IOException | JsonParseException | IllegalArgumentException e) {
            throw new IllegalStateException("[NEKO-4072] Failed to read stage data from " + path, e);
        }
    }

    /// Serializes and atomically writes permanent and temporary stages to `path` via a sibling
    /// temporary file, fsync, and strict atomic move (fail-closed on I/O errors).
    public static void writeFile(Path path, Set<String> permanent, Map<String, Long> temporary) {
        Objects.requireNonNull(path, "path");

        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", SCHEMA_VERSION);

        Set<String> normalizedPermanent = StageJsonCodec.normalizePermanent(permanent);
        root.add("permanent", StageJsonCodec.encodePermanentSorted(normalizedPermanent));
        root.add("temporary", StageJsonCodec.encodeTemporary(temporary, normalizedPermanent));

        byte[] bytes = (GSON.toJson(root) + "\n").getBytes(StandardCharsets.UTF_8);
        Path normalizedTarget = path.toAbsolutePath().normalize();
        String tempPrefix = "." + normalizedTarget.getFileName() + ".";
        try {
            AtomicFiles.writeBytes(normalizedTarget, bytes, tempPrefix, true);
        } catch (IOException e) {
            throw new IllegalStateException("[NEKO-4072] Failed to write stage data to " + path, e);
        }
    }

    private static StageData parseObject(JsonObject obj) {
        JsonElement verEl = obj.get("schemaVersion");
        if (verEl == null || verEl.isJsonNull()) {
            throw new IllegalStateException("[NEKO-4072] Missing required field 'schemaVersion'");
        }
        int version = StageJsonCodec.requireExactInt(
                verEl, "Field 'schemaVersion'", IllegalStateException::new);
        if (version != SCHEMA_VERSION) {
            throw new IllegalStateException("[NEKO-4072] Unsupported stage schemaVersion: " + version);
        }

        Set<String> permanent = StageJsonCodec.decodePermanent(
                obj.get("permanent"), true, "'permanent'", IllegalStateException::new);
        Map<String, Long> temporary = StageJsonCodec.decodeTemporary(
                obj.get("temporary"), permanent, true,
                OverlapPolicy.REJECT, "'temporary'", IllegalStateException::new);

        return new StageData(version, permanent, temporary);
    }

    private static String sanitizePlayerFileKey(String playerUuid) {
        if (playerUuid == null) {
            throw new IllegalArgumentException("[NEKO-4070] Player UUID must not be blank");
        }
        String trimmed = playerUuid.trim();
        if (trimmed.isEmpty()
                || trimmed.contains("/")
                || trimmed.contains("\\")
                || trimmed.contains("..")
                || trimmed.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("[NEKO-4070] Invalid player UUID for stage file: " + playerUuid);
        }
        return trimmed;
    }
}
