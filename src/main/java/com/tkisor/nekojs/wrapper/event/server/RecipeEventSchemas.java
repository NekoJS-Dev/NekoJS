package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldRole;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionJsonLoader;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionStorage;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/// A single recipe event's script draft and its view over the non-script layers.
final class RecipeEventSchemas {
    private static final Set<String> INPUT_KEYS = Set.of("ingredient", "ingredients", "input", "inputs", "key");
    private static final Set<String> OUTPUT_KEYS = Set.of("result", "results", "output", "outputs");

    private final RecipeTypeDefinitionRegistry base;
    private final RecipeTypeDefinitionRegistry.Builder builder = RecipeTypeDefinitionRegistry.builder();
    private RecipeTypeDefinitionRegistry script = RecipeTypeDefinitionRegistry.EMPTY;
    private RecipeTypeDefinitionRegistry current;
    private Map<String, RecipeTypeDefinition> bySerializer;

    RecipeEventSchemas(RecipeTypeDefinitionRegistry base) {
        this.base = base == null ? RecipeTypeDefinitionRegistry.EMPTY : base;
        current = this.base;
        bySerializer = index(current);
    }

    RecipeTypeDefinitionRegistry current() {
        return current;
    }

    RecipeTypeDefinitionRegistry script() {
        return script;
    }

    void register(String namespace, String name, JsonElement json) {
        RecipeTypeDefinition definition = RecipeTypeDefinitionJsonLoader.parse(
                namespace, name, json instanceof JsonObject object ? object : null);
        script = builder.add(definition).build();
        current = base.merge(script);
        bySerializer = index(current);
        RecipeTypeDefinitionStorage.updateScriptDraft(script);
    }

    /// Schemas address exact paths. Only recipes without a schema use recursive key matching.
    record Slots(Set<String> keys, boolean recursive) {}

    Slots inputKeysFor(JsonObject recipe) {
        return keysFor(recipe, RecipeFieldRole.INPUT, INPUT_KEYS);
    }

    Slots outputKeysFor(JsonObject recipe) {
        return keysFor(recipe, RecipeFieldRole.OUTPUT, OUTPUT_KEYS);
    }

    private Slots keysFor(JsonObject recipe, RecipeFieldRole role, Set<String> defaults) {
        RecipeTypeDefinition definition = definitionOf(recipe);
        if (definition == null) return new Slots(defaults, true);
        Set<String> paths = new LinkedHashSet<>();
        for (RecipeFieldDefinition field : definition.fields().values()) {
            if (field.role() != role) continue;
            String path = field.path();
            paths.add(path == null || path.isBlank() ? field.name() : path);
        }
        return new Slots(paths, false);
    }

    /// Prefer the registered name; aliases sharing a serializer follow registry order.
    private RecipeTypeDefinition definitionOf(JsonObject recipe) {
        JsonElement raw = recipe == null ? null : recipe.get("type");
        if (raw == null || !raw.isJsonPrimitive()) return null;
        String type = raw.getAsString();
        int colon = type.indexOf(':');
        if (colon > 0) {
            RecipeTypeDefinition direct = current.get(type.substring(0, colon), type.substring(colon + 1));
            if (direct != null) return direct;
        }
        return bySerializer.get(type);
    }

    private static Map<String, RecipeTypeDefinition> index(RecipeTypeDefinitionRegistry registry) {
        Map<String, RecipeTypeDefinition> result = new HashMap<>();
        for (String namespace : registry.namespaces()) {
            for (String name : registry.types(namespace)) {
                RecipeTypeDefinition definition = registry.get(namespace, name);
                if (definition != null && definition.type() != null) {
                    result.putIfAbsent(definition.type(), definition);
                }
            }
        }
        return result;
    }
}
