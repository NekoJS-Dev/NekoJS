package com.tkisor.nekojs.wrapper.viewer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecipeViewerSnapshotTest {
    @Test
    void informationSnapshotsAreImmutableAndStayAlignedWithEntries() {
        var event = new RecipeViewerInformationJS();
        event.addAll("ignored", null, "");
        event.addAll("first", "one", null, "", "two");
        var entries = event.entries();
        var groups = event.information();
        event.add("second", "three");

        assertEquals(List.of("first"), entries);
        assertEquals(List.of(List.of("one", "two")), groups);
        assertThrows(UnsupportedOperationException.class, groups::clear);
        assertThrows(UnsupportedOperationException.class, () -> groups.getFirst().add("extra"));
        assertEquals(List.of("first", "second"), event.entries());
        assertEquals(List.of(List.of("one", "two"), List.of("three")), event.information());
    }

    @Test
    void removalSnapshotsAreIndependentOfLaterRequests() {
        var categories = new RecipeViewerCategoryListJS();
        var recipes = new RecipeViewerRecipeListJS();
        categories.remove("crafting");
        recipes.remove("stick");
        assertNull(recipes.category());
        var categoryIds = categories.categories();
        var recipeIds = recipes.recipes();

        categories.remove("smelting");
        recipes.removeFromCategory("smelting", "glass");
        recipes.removeFromCategory("blasting", "iron");
        assertEquals(List.of("crafting"), categoryIds);
        assertEquals(List.of("stick"), recipeIds);
        assertEquals("blasting", recipes.category());
        assertEquals(List.of("stick", "glass", "iron"), recipes.recipes());
    }
}
