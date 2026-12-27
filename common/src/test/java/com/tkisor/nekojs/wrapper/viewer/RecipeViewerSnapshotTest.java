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
        assertEquals(List.of("stick"), recipes.globalRecipes());
    }

    @Test
    void targetedRequestsNeverRestrictGlobalRequestsRegardlessOfListenerOrder() {
        for (int globalPosition = 0; globalPosition <= 2; globalPosition++) {
            var event = new RecipeViewerRecipeListJS();
            if (globalPosition == 0) event.remove("demo:g");
            event.removeFromCategory("demo:a", "demo:one");
            if (globalPosition == 1) event.remove("demo:g");
            event.removeFromCategory("demo:b", "demo:two");
            if (globalPosition == 2) event.remove("demo:g");

            assertEquals("demo:b", event.category());
            assertEquals(3, event.recipes().size());
            assertTrue(event.recipes().containsAll(List.of("demo:one", "demo:two", "demo:g")));
            var global = event.globalRecipes();
            event.remove("demo:next");
            assertEquals(List.of("demo:g"), global);
            assertThrows(UnsupportedOperationException.class, global::clear);
        }
    }
}
