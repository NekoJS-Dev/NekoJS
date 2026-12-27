package com.tkisor.nekojs.api.recipe;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/// Serializer names found in the selected server packs' recipe JSON.
/// Discovery does not imply a corresponding recipe builder exists.
public final class RecipeJsonTypeCatalog {
    private static volatile Map<String, Set<String>> CATALOG = Map.of();

    private RecipeJsonTypeCatalog() {}

    public static void setCatalog(Map<String, Set<String>> catalog) {
        if (catalog == null) {
            CATALOG = Map.of();
            return;
        }
        Map<String, Set<String>> snapshot = new HashMap<>();
        catalog.forEach((namespace, types) -> snapshot.put(namespace,
                Collections.unmodifiableSet(new TreeSet<>(types))));
        CATALOG = Map.copyOf(snapshot);
    }

    /** Recipe types declared in JSON recipes of the given namespace (empty set when unknown). */
    public static Set<String> types(String namespace) {
        return CATALOG.getOrDefault(namespace, Set.of());
    }
}
