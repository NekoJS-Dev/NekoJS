package com.tkisor.nekojs.api.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/// Addresses fields in recipe JSON using dot notation and bracketed keys or indices.
public final class RecipeJsonPath {
    private RecipeJsonPath() {}

    private record Segment(String key, boolean quoted) {
        boolean isIndex() {
            return !quoted && isInteger(key);
        }
    }

    static void set(JsonObject root, String path, JsonElement value) {
        List<Segment> segments = segments(path);
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("Recipe JSON path cannot be empty");
        }

        JsonElement current = root;
        for (int i = 0; i < segments.size() - 1; i++) {
            Segment segment = segments.get(i);
            Segment next = segments.get(i + 1);
            current = childOrCreate(current, segment, next, path);
        }

        Segment last = segments.getLast();
        if (current.isJsonObject()) {
            current.getAsJsonObject().add(last.key(), value);
            return;
        }
        if (current.isJsonArray()) {
            JsonArray array = current.getAsJsonArray();
            int index = index(last, path);
            grow(array, index, nextContainer(null));
            array.set(index, value);
            return;
        }
        throw new IllegalArgumentException("Recipe JSON path does not point into an object or array: " + path);
    }

    static void remove(JsonObject root, String path) {
        List<Segment> segments = segments(path);
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("Recipe JSON path cannot be empty");
        }

        JsonElement current = root;
        for (int i = 0; i < segments.size() - 1; i++) {
            current = child(current, segments.get(i), path);
        }

        Segment last = segments.getLast();
        if (current.isJsonObject()) {
            current.getAsJsonObject().remove(last.key());
            return;
        }
        if (current.isJsonArray()) {
            JsonArray array = current.getAsJsonArray();
            int index = index(last, path);
            if (index < 0 || index >= array.size()) {
                throw new IllegalArgumentException("Recipe JSON path index out of bounds: " + path);
            }
            array.remove(index);
            return;
        }
        throw new IllegalArgumentException("Recipe JSON path does not point into an object or array: " + path);
    }

    /// Applies an edit to an existing field without creating missing containers.
    /// Returning `null` from the edit leaves the field alone.
    /// Returns whether the edit supplied a replacement.
    public static boolean replaceIfPresent(JsonObject root, String path, UnaryOperator<JsonElement> edit) {
        List<Segment> segments = segments(path);
        JsonElement value = root;
        for (int i = 0; i < segments.size(); i++) {
            Segment part = segments.get(i);
            boolean last = i == segments.size() - 1;
            if (value instanceof JsonObject object) {
                value = object.get(part.key());
                if (value == null) return false;
                if (last) {
                    JsonElement changed = edit.apply(value);
                    if (changed == null) return false;
                    object.add(part.key(), changed);
                    return true;
                }
            } else if (value instanceof JsonArray array && part.isIndex()) {
                int index = index(part, path);
                if (index < 0 || index >= array.size()) return false;
                value = array.get(index);
                if (last) {
                    JsonElement changed = edit.apply(value);
                    if (changed == null) return false;
                    array.set(index, changed);
                    return true;
                }
            } else {
                return false;
            }
        }
        return false;
    }

    private static JsonElement childOrCreate(JsonElement parent, Segment segment, Segment next, String path) {
        if (parent.isJsonObject()) {
            JsonObject object = parent.getAsJsonObject();
            JsonElement child = object.get(segment.key());
            if (child == null || child.isJsonNull()) {
                child = nextContainer(next);
                object.add(segment.key(), child);
            }
            return child;
        }
        if (parent.isJsonArray()) {
            JsonArray array = parent.getAsJsonArray();
            int index = index(segment, path);
            grow(array, index, nextContainer(next));
            JsonElement child = array.get(index);
            if (child.isJsonNull()) {
                child = nextContainer(next);
                array.set(index, child);
            }
            return child;
        }
        throw new IllegalArgumentException("Recipe JSON path cannot traverse primitive value: " + path);
    }

    private static JsonElement child(JsonElement parent, Segment segment, String path) {
        if (parent.isJsonObject()) {
            JsonElement child = parent.getAsJsonObject().get(segment.key());
            if (child == null) {
                throw new IllegalArgumentException("Recipe JSON path does not exist: " + path);
            }
            return child;
        }
        if (parent.isJsonArray()) {
            JsonArray array = parent.getAsJsonArray();
            int index = index(segment, path);
            if (index < 0 || index >= array.size()) {
                throw new IllegalArgumentException("Recipe JSON path index out of bounds: " + path);
            }
            return array.get(index);
        }
        throw new IllegalArgumentException("Recipe JSON path cannot traverse primitive value: " + path);
    }

    private static JsonElement nextContainer(Segment next) {
        return next != null && next.isIndex() ? new JsonArray() : new JsonObject();
    }

    private static void grow(JsonArray array, int index, JsonElement filler) {
        if (index < 0) {
            throw new IllegalArgumentException("Recipe JSON path array index cannot be negative: " + index);
        }
        while (array.size() <= index) {
            array.add(filler.deepCopy());
        }
    }

    private static List<Segment> segments(String path) {
        if (path == null || path.isBlank()) return List.of();

        List<Segment> segments = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean escaped = false;
        boolean bracket = false;
        char quote = 0;
        boolean bracketQuoted = false;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (escaped) {
                current.append(c);
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else {
                    current.append(c);
                }
            } else if (bracket) {
                if (c == '\'' || c == '"') {
                    quote = c;
                    bracketQuoted = true;
                } else if (c == ']') {
                    segments.add(new Segment(current.toString(), bracketQuoted));
                    current.setLength(0);
                    bracket = false;
                    bracketQuoted = false;
                } else if (!bracketQuoted || !Character.isWhitespace(c)) {
                    current.append(c);
                }
            } else if (c == '[') {
                if (!current.isEmpty()) {
                    segments.add(new Segment(current.toString(), false));
                    current.setLength(0);
                }
                bracket = true;
            } else if (c == '.') {
                if (!current.isEmpty()) {
                    segments.add(new Segment(current.toString(), false));
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (escaped) current.append('\\');
        if (quote != 0 || bracket) {
            throw new IllegalArgumentException("Recipe JSON path has an unterminated bracket or quote: " + path);
        }
        if (!current.isEmpty()) segments.add(new Segment(current.toString(), false));
        return segments;
    }

    private static int index(Segment segment, String path) {
        if (segment.quoted()) {
            throw new IllegalArgumentException("[NEKO-5013] Quoted recipe key cannot select an array element in " + path);
        }
        try {
            return Integer.parseInt(segment.key());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("[NEKO-5013] Recipe JSON path segment is not an array index in "
                    + path + ": " + segment.key(), e);
        }
    }

    private static boolean isInteger(String value) {
        if (value == null || value.isEmpty()) return false;
        boolean hasDigit = false;
        for (int i = 0; i < value.length(); i++) {
            if (i == 0 && value.charAt(i) == '-') continue;
            if (!Character.isDigit(value.charAt(i))) return false;
            hasDigit = true;
        }
        return hasDigit;
    }
}
