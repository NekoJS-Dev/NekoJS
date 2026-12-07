package com.tkisor.nekojs.api.catalog;

import java.util.List;

/// Immutable catalog DTO describing a recipe namespace for Probe type generation.
///
/// @param handlerMethods detailed handler method signatures for Probe type generation
public record RecipeNamespaceCatalogEntry(
        String namespace,
        Class<?> handlerClass,
        List<String> recipeTypes,
        boolean fallbackSupported,
        List<String> examples,
        List<RecipeHandlerMethodEntry> handlerMethods,
        List<RecipeSchemaTypeEntry> schemaTypes
) {
    public RecipeNamespaceCatalogEntry {
        recipeTypes = List.copyOf(recipeTypes == null ? List.of() : recipeTypes);
        examples = List.copyOf(examples == null ? List.of() : examples);
        handlerMethods = List.copyOf(handlerMethods == null ? List.of() : handlerMethods);
        schemaTypes = List.copyOf(schemaTypes == null ? List.of() : schemaTypes);
    }

    public RecipeNamespaceCatalogEntry(String namespace, Class<?> handlerClass,
                                        List<String> recipeTypes, boolean fallbackSupported,
                                        List<String> examples, List<RecipeHandlerMethodEntry> handlerMethods) {
        this(namespace, handlerClass, recipeTypes, fallbackSupported, examples, handlerMethods, List.of());
    }

    public RecipeNamespaceCatalogEntry(String namespace, Class<?> handlerClass,
                                        List<String> recipeTypes, boolean fallbackSupported, List<String> examples) {
        this(namespace, handlerClass, recipeTypes, fallbackSupported, examples, List.of(), List.of());
    }

    public RecipeNamespaceCatalogEntry(String namespace, Class<?> handlerClass, boolean fallbackSupported, List<String> examples) {
        this(namespace, handlerClass, List.of(), fallbackSupported, examples, List.of(), List.of());
    }

    public static RecipeNamespaceCatalogEntry of(String namespace, Class<?> handlerClass) {
        return new RecipeNamespaceCatalogEntry(namespace, handlerClass, List.of(), true, List.of(), List.of(), List.of());
    }

    /// Attaches schema type information to an existing entry.
    public RecipeNamespaceCatalogEntry withSchemaTypes(List<RecipeSchemaTypeEntry> types) {
        return new RecipeNamespaceCatalogEntry(namespace, handlerClass, recipeTypes,
                fallbackSupported, examples, handlerMethods, types);
    }
}
