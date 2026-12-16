package com.tkisor.nekojs.api.recipe.definition;

import com.google.gson.JsonElement;
import com.tkisor.nekojs.api.recipe.RecipeFieldRoles;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.Collections;

/// Builds recipe schemas from the results of a platform registry scan.
public final class RecipeSchemaAutoDiscovery {
    private RecipeSchemaAutoDiscovery() {}

    /// Skips recipe types without a namespace separator.
    public static RecipeTypeDefinitionRegistry discover(Supplier<DiscoveredRecipeTypes> scanner) {
        return discover(scanner, Map.of());
    }

    /// Platform defaults fill omitted optional arguments when the serializer requires explicit JSON.
    static RecipeTypeDefinitionRegistry discover(Supplier<DiscoveredRecipeTypes> scanner,
                                                  Map<String, Map<String, JsonElement>> defaults) {
        DiscoveredRecipeTypes discovered = scanner.get();
        RecipeTypeDefinitionRegistry.Builder builder = RecipeTypeDefinitionRegistry.builder();

        for (var entry : discovered.types().entrySet()) {
            String fullType = entry.getKey(); // e.g. "minecraft:crafting_shaped"
            int colon = fullType.indexOf(':');
            if (colon < 0) continue;

            String namespace = fullType.substring(0, colon);
            String name = fullType.substring(colon + 1);
            String prefix = namespace + "_" + name;

            // Positional arguments follow role order: outputs, inputs, then other fields.
            List<DiscoveredRecipeKey> sortedKeys = new ArrayList<>(entry.getValue());
            sortedKeys.sort((a, b) -> Integer.compare(keyRolePriority(a.name()), keyRolePriority(b.name())));

            Map<String, RecipeFieldDefinition> fields = new LinkedHashMap<>();
            List<String> orderedKeys = new ArrayList<>();

            var fieldDefaults = defaults.getOrDefault(fullType, Map.of());
            for (DiscoveredRecipeKey key : sortedKeys) {
                RecipeFieldDefinition field = new RecipeFieldDefinition(
                        key.name(), key.name(), key.kind(), key.isList(), key.optional(),
                        key.optional() ? fieldDefaults.get(key.name()) : null,
                        RecipeFieldRoles.roleOfName(key.name()), key.valueCodec(), true
                );
                fields.put(key.name(), field);
                orderedKeys.add(key.name());
            }

            List<String> unique = sortedKeys.stream()
                    .filter(k -> RecipeFieldRoles.roleOfName(k.name()) == RecipeFieldRole.OUTPUT)
                    .map(DiscoveredRecipeKey::name)
                    .toList();
            List<List<String>> constructors = buildConstructors(orderedKeys, sortedKeys);
            builder.add(new RecipeTypeDefinition(namespace, name, fullType, prefix, constructors, fields, unique));
        }

        return builder.build();
    }

    private static int keyRolePriority(String name) {
        return switch (RecipeFieldRoles.roleOfName(name)) {
            case OUTPUT -> 0;
            case INPUT -> 1;
            case OTHER -> 2;
        };
    }

    private static List<List<String>> buildConstructors(List<String> orderedKeys, List<DiscoveredRecipeKey> keyInfos) {
        List<List<String>> constructors = new ArrayList<>();

        int requiredCount = 0;
        for (DiscoveredRecipeKey key : keyInfos) {
            if (!key.optional()) requiredCount++;
        }

        if (requiredCount == 0) {
            constructors.add(List.copyOf(orderedKeys));
            return constructors;
        }

        constructors.add(List.copyOf(orderedKeys));
        // The shorter signature takes a prefix, so optional keys must come last.
        if (requiredCount < orderedKeys.size()) {
            constructors.add(List.copyOf(orderedKeys.subList(0, requiredCount)));
        }

        return constructors;
    }

    /**
     * Platform-specific recipe type scanner result.
     */
    public record DiscoveredRecipeTypes(Map<String, List<DiscoveredRecipeKey>> types) {
        public DiscoveredRecipeTypes {
            if (types == null) {
                types = Map.of();
            } else {
                Map<String, List<DiscoveredRecipeKey>> copy = new LinkedHashMap<>();
                for (var entry : types.entrySet()) {
                    copy.put(entry.getKey(), entry.getValue() == null ? List.of() : List.copyOf(entry.getValue()));
                }
                types = Collections.unmodifiableMap(copy);
            }
        }
        public static DiscoveredRecipeTypes of(Map<String, List<DiscoveredRecipeKey>> types) {
            return new DiscoveredRecipeTypes(types);
        }
    }

    /**
     * Describes a single key/field in a discovered recipe type.
     */
    public record DiscoveredRecipeKey(
            String name,
            RecipeFieldKind kind,
            boolean optional,
            boolean isList,
            RecipeFieldValueCodec valueCodec
    ) {
        public DiscoveredRecipeKey(String name, RecipeFieldKind kind, boolean optional, boolean isList) {
            this(name, kind, optional, isList, null);
        }
        public static DiscoveredRecipeKey required(String name, RecipeFieldKind kind) {
            return new DiscoveredRecipeKey(name, kind, false, false);
        }

        public static DiscoveredRecipeKey optional(String name, RecipeFieldKind kind) {
            return new DiscoveredRecipeKey(name, kind, true, false);
        }

        public static DiscoveredRecipeKey list(DiscoveredRecipeKey inner) {
            return new DiscoveredRecipeKey(inner.name(), inner.kind(), inner.optional(), true, inner.valueCodec());
        }
    }
}
