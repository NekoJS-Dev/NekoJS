package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.EventCatalogEntry;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.bindings.event.BlockEvents;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalog;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks the catalog metadata and script-visible payload methods of
/// `ItemEvents.modification` and `BlockEvents.modification`. For runtime behavior, see
/// `Ticket39ModificationScriptE2ETest` and `Ticket39BlockModificationScriptE2ETest`.
class Ticket39ModificationEventSurfaceTest {

    private static IPluginRuntime runtimeWith(Map<String, EventGroup> groups) {
        return new StubRuntime(groups);
    }

    private static Optional<EventCatalogEntry> entryOf(List<EventCatalogEntry> entries, String group, String name) {
        return entries.stream().filter(e -> e.group().equals(group) && e.name().equals(name)).findFirst();
    }

    private static void assertPostedObjectBus(EventCatalogEntry entry, Class<?> payload) {
        assertEquals(payload, entry.eventType(), "payload class is the collecting payload (unchanged public面)");
        assertEquals(ScriptType.SERVER, entry.scriptType(),
                "modification is a server-side, platform-posted bus");
        assertFalse(entry.cancellable(), "posted-object modification bus is not cancellable");
        assertFalse(entry.dispatchable(), "modification is not key-dispatched");
        assertFalse(entry.scriptDefined(), "modification is a native payload bus, not a script event");
    }

    @Test
    void modificationBusesAppearExactlyOnceInTheCatalogWithTheirPayloads() {
        Map<String, EventGroup> groups = new LinkedHashMap<>();
        groups.put("ItemEvents", ItemEvents.GROUP);
        groups.put("BlockEvents", BlockEvents.GROUP);
        List<EventCatalogEntry> entries = NekoScriptCatalog.events(runtimeWith(groups));

        EventCatalogEntry item = entryOf(entries, "ItemEvents", "modification").orElseThrow(
                () -> new AssertionError("ItemEvents.modification missing from the catalog"));
        assertPostedObjectBus(item, ItemModificationEventJS.class);
        assertEquals(1, entries.stream()
                        .filter(e -> e.group().equals("ItemEvents") && e.name().equals("modification")).count(),
                "exactly one catalog entry per bus (no duplicate declaration)");

        EventCatalogEntry block = entryOf(entries, "BlockEvents", "modification").orElseThrow(
                () -> new AssertionError("BlockEvents.modification missing from the catalog"));
        assertPostedObjectBus(block, BlockModificationEventJS.class);
    }

    @Test
    void payloadSurfaceKeepsTheScriptVisibleDeclarationEntryPoint() throws Exception {
        assertEquals(void.class, ItemModificationEventJS.class
                .getMethod("modify", String.class, Consumer.class).getReturnType());
        assertTrue(ItemModificationEventJS.class.getMethod("getModifiedCount").getReturnType() == int.class);
        assertEquals(void.class, BlockModificationEventJS.class
                .getMethod("modify", String.class, Consumer.class).getReturnType());
        assertTrue(BlockModificationEventJS.class.getMethod("getModifiedCount").getReturnType() == int.class);
    }

    private static final class StubRuntime implements IPluginRuntime {
        private final Map<String, EventGroup> groups;

        StubRuntime(Map<String, EventGroup> groups) {
            this.groups = groups;
        }

        @Override public Map<String, Binding> bindings(ScriptType type) { return Map.of(); }
        @Override public Map<String, EventGroup> eventGroups() { return groups; }
        @Override public List<JSTypeAdapter<?>> adapters() { return List.of(); }
        @Override public List<TypeDocCatalogEntry> typeDocs() { return List.of(); }
        @Override public List<ManualDeclarationCatalogEntry> manualDeclarations() { return List.of(); }
        @Override public Map<String, String> nodeModules() { return Map.of(); }
        @Override public Map<String, RecipeNamespaceEntry> recipeNamespaces() { return Map.of(); }
        @Override public void beforeRecipeLoading(RecipeLifecycleContext context) {}
        @Override public void afterRecipes(RecipeLifecycleContext context) {}
        @Override public void fireInit() {}
        @Override public void fireInitStartup() {}
        @Override public void fireAfterInit() {}
        @Override public void fireBeforeScriptsLoaded(ScriptType type) {}
        @Override public void fireAfterScriptsLoaded(ScriptType type) {}
        @Override public ApiRuntimeView apiRuntime(EnvironmentKey environment) { return null; }
        @Override public Object managedApiImplementation(ApiSymbolId globalId) { return null; }
    }
}
