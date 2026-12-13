package com.tkisor.nekojs.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.JSTypeAdapter;
import java.util.List;
import java.util.Map;

import static com.tkisor.nekojs.api.AdapterInputShape.*;
import graal.graalvm.polyglot.Value;

public final class JsonObjectAdapter implements JSTypeAdapter<JsonObject> {

    @Override
    public Class<JsonObject> getTargetClass() {
        return JsonObject.class;
    }

    @Override
    public List<AdapterInputShape> inputShapes() {
        return List.of(
                self(),
                object());
    }

    @Override
    public boolean test(Value value) {
        return value.hasMembers();
    }

    @Override
    public JsonObject apply(Value value) {
        return convertValueToJsonObject(value);
    }

    public static JsonObject convertValueToJsonObject(Value value) {
        JsonObject obj = new JsonObject();
        for (String key : value.getMemberKeys()) {
            obj.add(key, convertValueToJson(value.getMember(key)));
        }
        return obj;
    }

    /**
     * Wraps a string as a gson {@link JsonPrimitive} so adapters that go through the JsonElement
     * path (such as the string branch of {@code CodecAdapter}) can reuse it.
     */
    public static JsonElement primitiveJson(String s) {
        return new JsonPrimitive(s);
    }

    public static JsonElement convertValueToJson(Value value) {
        if (value.isNull()) return JsonNull.INSTANCE;
        if (value.isBoolean()) return new JsonPrimitive(value.asBoolean());

        if (value.isNumber()) {
            if (value.fitsInInt()) {
                return new JsonPrimitive(value.asInt());
            } else if (value.fitsInLong()) {
                return new JsonPrimitive(value.asLong());
            } else {
                return new JsonPrimitive(value.asDouble());
            }
        }

        if (value.isString()) return new JsonPrimitive(value.asString());

        if (value.hasArrayElements()) {
            JsonArray array = new JsonArray();
            for (long i = 0; i < value.getArraySize(); i++) {
                array.add(convertValueToJson(value.getArrayElement(i)));
            }
            return array;
        }

        if (value.hasMembers()) {
            return convertValueToJsonObject(value);
        }

        return new JsonPrimitive(value.toString());
    }

    /// Converts maps, lists, strings, numbers, booleans and Graal values to a Gson tree.
    /// Existing JSON elements pass through; `null` becomes JSON null.
    /// Other host types are rejected rather than stringified.
    public static JsonElement convertHostValueToJson(Object value) {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof Value graalValue) return convertValueToJson(graalValue);
        if (value instanceof JsonElement element) return element;
        if (value instanceof String text) return new JsonPrimitive(text);
        if (value instanceof Boolean bool) return new JsonPrimitive(bool);
        if (value instanceof Number number) return new JsonPrimitive(number);
        if (value instanceof Map<?, ?> map) {
            JsonObject object = new JsonObject();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                object.add(String.valueOf(entry.getKey()), convertHostValueToJson(entry.getValue()));
            }
            return object;
        }
        if (value instanceof List<?> list) {
            JsonArray array = new JsonArray();
            for (Object element : list) {
                array.add(convertHostValueToJson(element));
            }
            return array;
        }
        throw new IllegalArgumentException(
                "Cannot serialize value of type " + value.getClass().getName()
                        + " to JSON; expected a JS object, array, string, number, or boolean");
    }
}