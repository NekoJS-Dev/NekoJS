package com.tkisor.nekojs.core.api.json;

import com.tkisor.nekojs.api.data.JsonValue;
import com.tkisor.nekojs.api.error.ApiErrorCodes;
import com.tkisor.nekojs.api.error.ApiInvocationException;
import com.tkisor.nekojs.core.api.storage.ManagedFileStore;
import com.tkisor.nekojs.core.api.storage.ManagedFileStore.ResolvedPath;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

public final class JsonFileStore {
    public static final int MAX_FILE_BYTES = JsonValue.MAX_INPUT_CHARS * 3;
    private static final ManagedFileStore.Format FORMAT = new ManagedFileStore.Format(
            "JSON", ApiErrorCodes.JSON_PATH_FORBIDDEN, ApiErrorCodes.JSON_IO_ERROR,
            ApiErrorCodes.JSON_ATOMIC_WRITE_FAILED, ApiErrorCodes.JSON_FILE_TOO_LARGE,
            "JSON file exceeds the supported size");

    private final ManagedFileStore files;

    public JsonFileStore(Path dataRoot) {
        this(dataRoot, ManagedFileStore::atomicReplace);
    }

    JsonFileStore(Path dataRoot, AtomicMover atomicMover) {
        files = new ManagedFileStore(dataRoot, FORMAT, MAX_FILE_BYTES, atomicMover);
    }

    public JsonValue read(String rawPath) {
        return files.read(rawPath, JsonFileStore::decode);
    }

    private static JsonValue decode(ResolvedPath path, byte[] bytes) {
        try {
            String source = decodeUtf8(bytes);
            if (source.startsWith("\uFEFF")) {
                throw path.error(ApiErrorCodes.INVALID_JSON, "JSON files must not include a byte-order mark", null);
            }
            return JsonValueParser.parse(source);
        } catch (JsonValueException error) {
            throw codecError(path, error);
        } catch (CharacterCodingException error) {
            throw path.error(ApiErrorCodes.INVALID_JSON, "JSON file is not valid UTF-8", error);
        }
    }

    public void write(String rawPath, JsonValue value) {
        files.write(rawPath, path -> {
            try {
                return JsonValueSerializer.pretty(value).getBytes(StandardCharsets.UTF_8);
            } catch (JsonValueException error) {
                throw codecError(path, error);
            }
        });
    }

    private static String decodeUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    private static ApiInvocationException codecError(ResolvedPath path, JsonValueException error) {
        String code = error.reason() == JsonValueException.Reason.LIMIT_EXCEEDED
                ? ApiErrorCodes.JSON_LIMIT_EXCEEDED
                : ApiErrorCodes.INVALID_JSON;
        return path.error(code, "JSON file is not valid", error);
    }

    @FunctionalInterface
    interface AtomicMover extends ManagedFileStore.AtomicMover {}
}
