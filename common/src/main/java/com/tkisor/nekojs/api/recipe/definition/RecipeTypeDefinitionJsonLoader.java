package com.tkisor.nekojs.api.recipe.definition;

import com.tkisor.nekojs.api.recipe.RecipeFieldRoles;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/// Parses data-driven and script-registered JSON recipe schema definitions into
/// [RecipeTypeDefinition] instances, reporting malformed definitions with `[NEKO-5210]`.
public final class RecipeTypeDefinitionJsonLoader {
    private RecipeTypeDefinitionJsonLoader() {}

    /// Validated `(namespace, name)` pair split from a `"namespace:name"` recipe schema identifier.
    public record TypeId(String namespace, String name) {}

    /// Splits and validates a `"namespace:name"` recipe schema identifier.
    public static TypeId parseTypeId(String typeId) {
        if (typeId == null || typeId.isBlank() || containsWhitespace(typeId)) {
            throw invalid(String.valueOf(typeId), "type id must be a non-blank 'namespace:name' string without whitespace");
        }
        int colon = typeId.indexOf(':');
        if (colon <= 0 || colon >= typeId.length() - 1 || typeId.indexOf(':', colon + 1) >= 0) {
            throw invalid(typeId, "type id must contain exactly one ':' separating non-empty namespace and name");
        }
        String namespace = typeId.substring(0, colon);
        String name = typeId.substring(colon + 1);
        validateTypeSegments(namespace, name);
        return new TypeId(namespace, name);
    }

    /// Validates that `namespace` and `name` are non-blank and free of `:` or whitespace.
    public static void validateTypeSegments(String namespace, String name) {
        if (namespace == null || namespace.isBlank() || namespace.indexOf(':') >= 0 || containsWhitespace(namespace)) {
            throw invalid(namespace + ":" + name, "namespace must be non-blank and contain no ':' or whitespace");
        }
        if (name == null || name.isBlank() || name.indexOf(':') >= 0 || containsWhitespace(name)) {
            throw invalid(namespace + ":" + name, "name must be non-blank and contain no ':' or whitespace");
        }
    }

    /// Parses and validates a JSON schema object for `namespace:name`.
    public static RecipeTypeDefinition parse(String namespace, String name, JsonObject json) {
        validateTypeSegments(namespace, name);
        String key = namespace + ":" + name;
        if (json == null) {
            throw invalid(key, "definition must be a JSON object");
        }
        String type = optionalNonBlankString(json, "type", key, key);
        String idPrefix = parseIdPrefix(json, key, namespace + "_" + name);
        Map<String, RecipeFieldDefinition> fields = fields(json, key);
        List<List<String>> constructors = constructors(json, fields, key);
        RecipeTypeDefinition.validateConstructors(namespace, name, fields, constructors);
        List<String> unique = parseUnique(json, key);
        return new RecipeTypeDefinition(namespace, name, type, idPrefix, constructors, fields, unique);
    }

    private static String parseIdPrefix(JsonObject json, String key, String fallback) {
        if (hasNonNull(json, "id_prefix")) {
            return requireNonBlankString(json.get("id_prefix"), "id_prefix", key);
        }
        if (hasNonNull(json, "idPrefix")) {
            return requireNonBlankString(json.get("idPrefix"), "idPrefix", key);
        }
        return fallback;
    }

    private static Map<String, RecipeFieldDefinition> fields(JsonObject json, String key) {
        JsonElement rawFields = json.get("fields");
        if (rawFields == null || !rawFields.isJsonObject()) {
            throw invalid(key, "'fields' must be a non-empty JSON object");
        }
        JsonObject object = rawFields.getAsJsonObject();
        if (object.isEmpty()) {
            throw invalid(key, "'fields' must not be empty");
        }
        Map<String, RecipeFieldDefinition> fields = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.isBlank()) {
                throw invalid(key, "field name must not be blank");
            }
            if (entry.getValue() == null || !entry.getValue().isJsonObject()) {
                throw invalid(key, "field '" + name + "' definition must be a JSON object");
            }
            JsonObject field = entry.getValue().getAsJsonObject();
            String fieldScope = key + "." + name;
            String path = optionalNonBlankString(field, "path", fieldScope, name);
            RecipeFieldKind kind = parseKind(field, fieldScope);
            boolean array = optionalBoolean(field, "array", fieldScope, false);
            boolean optional = optionalBoolean(field, "optional", fieldScope, false);
            JsonElement defaultValue = field.has("default") ? field.get("default") : null;
            RecipeFieldRole role = parseRole(field, name, fieldScope);
            fields.put(name, new RecipeFieldDefinition(name, path, kind, array, optional, defaultValue, role));
        }
        return Collections.unmodifiableMap(fields);
    }

    private static RecipeFieldKind parseKind(JsonObject field, String fieldScope) {
        if (!hasNonNull(field, "kind")) {
            return RecipeFieldKind.JSON;
        }
        String raw = requireNonBlankString(field.get("kind"), "kind", fieldScope);
        try {
            return RecipeFieldKind.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "[NEKO-5210] Unknown recipe field kind '" + raw + "' in " + fieldScope, e);
        }
    }

    private static RecipeFieldRole parseRole(JsonObject field, String name, String fieldScope) {
        if (!hasNonNull(field, "role")) {
            return RecipeFieldRoles.roleOfName(name);
        }
        String raw = requireNonBlankString(field.get("role"), "role", fieldScope);
        try {
            return RecipeFieldRole.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "[NEKO-5210] Unknown recipe field role '" + raw + "' in " + fieldScope, e);
        }
    }

    private static List<List<String>> constructors(JsonObject json, Map<String, RecipeFieldDefinition> fields, String key) {
        if (!hasNonNull(json, "constructors")) {
            return List.of(List.copyOf(fields.keySet()));
        }
        JsonElement rawConstructors = json.get("constructors");
        if (!rawConstructors.isJsonArray()) {
            throw invalid(key, "'constructors' must be an array of field-name arrays");
        }
        JsonArray array = rawConstructors.getAsJsonArray();
        if (array.isEmpty()) {
            return List.of(List.copyOf(fields.keySet()));
        }
        List<List<String>> constructors = new ArrayList<>();
        for (JsonElement element : array) {
            if (element == null || !element.isJsonArray()) {
                throw invalid(key, "each constructor entry must be an array of field names");
            }
            List<String> constructor = new ArrayList<>();
            for (JsonElement fieldName : element.getAsJsonArray()) {
                String name = requireNonBlankString(fieldName, "constructor field name", key);
                if (!fields.containsKey(name)) {
                    throw invalid(key, "constructor references unknown field '" + name + "'");
                }
                constructor.add(name);
            }
            constructors.add(List.copyOf(constructor));
        }
        return List.copyOf(constructors);
    }

    private static List<String> parseUnique(JsonObject json, String key) {
        if (!hasNonNull(json, "unique")) {
            return List.of();
        }
        JsonElement rawUnique = json.get("unique");
        if (!rawUnique.isJsonArray()) {
            throw invalid(key, "'unique' must be an array of strings");
        }
        List<String> result = new ArrayList<>();
        for (JsonElement e : rawUnique.getAsJsonArray()) {
            result.add(requireNonBlankString(e, "unique entry", key));
        }
        return List.copyOf(result);
    }

    private static boolean hasNonNull(JsonObject object, String key) {
        return object != null && object.has(key) && !object.get(key).isJsonNull();
    }

    private static String optionalNonBlankString(JsonObject object, String property, String scope, String fallback) {
        if (!hasNonNull(object, property)) {
            return fallback;
        }
        return requireNonBlankString(object.get(property), property, scope);
    }

    private static String requireNonBlankString(JsonElement element, String property, String scope) {
        if (element == null || !element.isJsonPrimitive()) {
            throw invalid(scope, "'" + property + "' must be a non-blank string");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isString()) {
            throw invalid(scope, "'" + property + "' must be a non-blank string");
        }
        String value = primitive.getAsString();
        if (value.isBlank()) {
            throw invalid(scope, "'" + property + "' must not be blank");
        }
        return value;
    }

    private static boolean optionalBoolean(JsonObject object, String property, String scope, boolean fallback) {
        if (!hasNonNull(object, property)) {
            return fallback;
        }
        JsonElement element = object.get(property);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw invalid(scope, "'" + property + "' must be a boolean");
        }
        return element.getAsBoolean();
    }

    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static IllegalArgumentException invalid(String scope, String detail) {
        return new IllegalArgumentException("[NEKO-5210] Invalid recipe definition " + scope + ": " + detail);
    }
}
