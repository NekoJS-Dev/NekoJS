package com.tkisor.nekojs.api.recipe;

import java.util.List;

/// Shared introspection keys for the `event.recipes` registry proxy.
public final class RecipeRegistryKeys {
    public static final String NAMESPACES = "namespaces";
    public static final String TYPES = "types";
    public static final String HAS_NAMESPACE = "hasNamespace";
    public static final String HAS_TYPE = "hasType";
    public static final String DESCRIBE = "describeType";
    public static final List<String> HELPER_KEYS = List.of(NAMESPACES, TYPES, HAS_NAMESPACE, HAS_TYPE, DESCRIBE);

    private RecipeRegistryKeys() {}
}
