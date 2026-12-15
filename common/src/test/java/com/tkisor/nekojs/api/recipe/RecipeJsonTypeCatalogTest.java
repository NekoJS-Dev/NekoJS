package com.tkisor.nekojs.api.recipe;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeJsonTypeCatalogTest {

    @Test
    void queriesByNamespaceAndForgetsReplacedEntries() {
        RecipeJsonTypeCatalog.setCatalog(null);
        try {
            assertTrue(RecipeJsonTypeCatalog.types("anything").isEmpty());
            RecipeJsonTypeCatalog.setCatalog(Map.of(
                    "thermalfoundation", Set.of("machine", "alloy"),
                    "forestry", Set.of("carpenter")));
            assertEquals(Set.of("machine", "alloy"), RecipeJsonTypeCatalog.types("thermalfoundation"));
            assertEquals(Set.of("carpenter"), RecipeJsonTypeCatalog.types("forestry"));
            assertTrue(RecipeJsonTypeCatalog.types("unknown").isEmpty());

            RecipeJsonTypeCatalog.setCatalog(Map.of("moda", Set.of("x")));
            assertEquals(Set.of("x"), RecipeJsonTypeCatalog.types("moda"));
            RecipeJsonTypeCatalog.setCatalog(Map.of("modb", Set.of("y")));
            assertTrue(RecipeJsonTypeCatalog.types("moda").isEmpty(), "replacing the catalog must remove old keys");
            assertEquals(Set.of("y"), RecipeJsonTypeCatalog.types("modb"));
        } finally {
            RecipeJsonTypeCatalog.setCatalog(null);
        }
    }
}
