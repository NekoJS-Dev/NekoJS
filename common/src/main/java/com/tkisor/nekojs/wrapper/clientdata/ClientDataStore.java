package com.tkisor.nekojs.wrapper.clientdata;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.tkisor.nekojs.core.JsonObjectAdapter;
import graal.graalvm.polyglot.Value;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.lang.reflect.Array;

/// Stores server updates for the read-only `clientData` script binding. Packet handlers call
/// {@link #accept(String, JsonElement)} on the client main thread. Disconnect and world-change
/// hooks call {@link #clear()}.
///
/// See {@link #toJsonElement(Object)} and {@link #jsonToObject} for the supported values and
/// numeric conversions.
public final class ClientDataStore {

    /// Maximum length of a non-blank key.
    public static final int MAX_KEY_LENGTH = 256;

    /// Shared by the client packet handler and all script types.
    public static final ClientDataStore SHARED = new ClientDataStore();

    private final Map<String, JsonElement> data = new ConcurrentHashMap<>();

    /// Stores the last value written for each key.
    public void accept(String key, JsonElement value) {
        data.put(requireKey(key), requireValue(value));
    }

    /** Returns the value for the key converted back into a script-friendly object, or {@code null}
     * when the key is missing or its value is JSON null. */
    public Object get(String key) {
        JsonElement element = data.get(requireKey(key));
        return element == null ? null : jsonToObject(element);
    }

    /** Tells whether the key exists. This also returns {@code true} when the value is JSON null,
     * which distinguishes it from a {@code null} returned by {@link #get}. */
    public boolean has(String key) {
        return data.containsKey(requireKey(key));
    }

    /** Returns a snapshot of all current keys, in no particular order. */
    public Set<String> keys() {
        return Set.copyOf(data.keySet());
    }

    /** Returns the current number of entries. */
    public int size() {
        return data.size();
    }

    /** Drops all data. Called by the disconnect and world-change hooks. */
    public void clear() {
        data.clear();
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "client data key must be non-blank and at most " + MAX_KEY_LENGTH + " characters");
        }
        return key;
    }

    private static JsonElement requireValue(JsonElement value) {
        if (value == null) {
            throw new IllegalArgumentException("client data value must not be null (use JsonNull for JSON null)");
        }
        return value;
    }

    /// Converts null, strings, characters, booleans, numbers, maps, collections and arrays to JSON.
    /// An existing {@link JsonElement} passes through unchanged. Graal {@link Value} inputs use
    /// {@link JsonObjectAdapter#convertValueToJson}. Other Java types cause an
    /// {@link IllegalArgumentException}.
    public static JsonElement toJsonElement(Object value) {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof JsonElement element) return element;
        if (value instanceof Boolean bool) return new JsonPrimitive(bool);
        if (value instanceof String string) return new JsonPrimitive(string);
        if (value instanceof Character character) return new JsonPrimitive(character);
        if (value instanceof Number number) {
            // Only boxed byte, short, int and long inputs use integer precision.
            if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
                return new JsonPrimitive(number.longValue());
            }
            return new JsonPrimitive(number.doubleValue());
        }
        if (value instanceof Map<?, ?> map) {
            JsonObject object = new JsonObject();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                object.add(String.valueOf(entry.getKey()), toJsonElement(entry.getValue()));
            }
            return object;
        }
        if (value instanceof Collection<?> collection) {
            JsonArray array = new JsonArray();
            for (Object element : collection) {
                array.add(toJsonElement(element));
            }
            return array;
        }
        if (value.getClass().isArray()) {
            JsonArray array = new JsonArray();
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                array.add(toJsonElement(Array.get(value, i)));
            }
            return array;
        }
        if (value instanceof Value graalValue) {
            return JsonObjectAdapter.convertValueToJson(graalValue);
        }
        throw new IllegalArgumentException(
                "client data values must be JSON types (string/number/bool/object/array), got "
                        + value.getClass().getName());
    }

    /// Converts a {@link JsonElement} to script values, using maps for objects and lists for arrays.
    /// Numbers with a decimal point or exponent use {@link Double}; other numbers use {@link Long}.
    /// Values outside the range or precision of these types may lose information.
    public static Object jsonToObject(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (element.isJsonPrimitive()) {
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            if (primitive.isBoolean()) return primitive.getAsBoolean();
            if (primitive.isString()) return primitive.getAsString();
            if (primitive.isNumber()) {
                String raw = primitive.getAsString();
                if (raw.indexOf('.') < 0 && raw.indexOf('e') < 0 && raw.indexOf('E') < 0) {
                    return primitive.getAsLong();
                }
                return primitive.getAsDouble();
            }
            return primitive.getAsString();
        }
        if (element.isJsonArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonElement child : element.getAsJsonArray()) {
                list.add(jsonToObject(child));
            }
            return list;
        }
        if (element.isJsonObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                map.put(entry.getKey(), jsonToObject(entry.getValue()));
            }
            return map;
        }
        return null;
    }
}
