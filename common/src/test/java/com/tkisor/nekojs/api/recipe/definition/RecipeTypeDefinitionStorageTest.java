package com.tkisor.nekojs.api.recipe.definition;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class RecipeTypeDefinitionStorageTest {

    @AfterEach
    void resetStorage() {
        RecipeTypeDefinitionStorage.setAutoDiscovered(RecipeTypeDefinitionRegistry.EMPTY);
        RecipeTypeDefinitionStorage.replace(RecipeTypeDefinitionRegistry.EMPTY);
        RecipeTypeDefinitionStorage.setPluginOverrides(RecipeTypeDefinitionRegistry.EMPTY);
        RecipeTypeDefinitionStorage.replaceScript(RecipeTypeDefinitionRegistry.EMPTY);
    }

    private static RecipeTypeDefinition def(String ns, String name) {
        return def(ns, name, ns + "_" + name);
    }

    private static RecipeTypeDefinition def(String ns, String name, String prefix) {
        return new RecipeTypeDefinition(ns, name, ns + ":" + name, prefix,
                List.of(), Map.of(), List.of());
    }

    @Test
    void scriptLayerWinsOverAllOthers() {
        RecipeTypeDefinitionStorage.setAutoDiscovered(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "type", "auto_prefix")).build());
        RecipeTypeDefinitionStorage.replace(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "type", "data_prefix")).build());
        RecipeTypeDefinitionStorage.setPluginOverrides(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "type", "plugin_prefix")).build());
        RecipeTypeDefinitionStorage.replaceScript(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "type", "script_prefix")).build());

        var current = RecipeTypeDefinitionStorage.current().get("mod", "type");
        assertNotNull(current);
        assertEquals("script_prefix", current.prefix(), "script layer must override data/plugin/auto layers");
    }

    @Test
    void emptyScriptLayerDoesNotHideLowerLayers() {
        RecipeTypeDefinitionStorage.setAutoDiscovered(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "auto")).build());
        RecipeTypeDefinitionStorage.replaceScript(RecipeTypeDefinitionRegistry.EMPTY);
        assertNotNull(RecipeTypeDefinitionStorage.current().get("mod", "auto"),
                "empty script layer must not hide lower layers");
    }

    @Test
    void nonScriptExcludesCommittedScriptAndActiveDraft() {
        RecipeTypeDefinitionStorage.setAutoDiscovered(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "shared", "auto")).add(def("mod", "auto_only")).build());
        RecipeTypeDefinitionStorage.setPluginOverrides(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "shared", "plugin")).build());
        RecipeTypeDefinitionStorage.replace(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "shared", "data")).build());
        RecipeTypeDefinitionStorage.replaceScript(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "shared", "script")).add(def("mod", "script_only")).build());

        var nonScript = RecipeTypeDefinitionStorage.nonScript();
        assertEquals("data", nonScript.get("mod", "shared").prefix());
        assertNotNull(nonScript.get("mod", "auto_only"));
        assertNull(nonScript.get("mod", "script_only"));

        RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeTypeDefinitionStorage.updateScriptDraft(
                    RecipeTypeDefinitionRegistry.builder().add(def("mod", "draft_only")).build());
            assertNull(RecipeTypeDefinitionStorage.nonScript().get("mod", "draft_only"));
            assertEquals("data", RecipeTypeDefinitionStorage.nonScript().get("mod", "shared").prefix());
            return null;
        });
    }

    @Test
    void scriptDraftIsVisibleOnCurrentThreadAndRestoredOnNormalExitAndException() throws Exception {
        RecipeTypeDefinitionStorage.setAutoDiscovered(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "base")).build());
        RecipeTypeDefinitionStorage.replaceScript(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "committed", "committed_prefix")).build());

        String observedOnOtherThread = RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            assertNull(RecipeTypeDefinitionStorage.current().get("mod", "committed"),
                    "fresh draft must hide previously committed script schemas");
            assertNotNull(RecipeTypeDefinitionStorage.current().get("mod", "base"));

            RecipeTypeDefinitionStorage.updateScriptDraft(
                    RecipeTypeDefinitionRegistry.builder().add(def("mod", "draft_type", "draft_prefix")).build());
            assertEquals("draft_prefix", RecipeTypeDefinitionStorage.current().get("mod", "draft_type").prefix());

            AtomicReference<String> otherThreadSeen = new AtomicReference<>();
            Thread other = new Thread(() -> {
                var reg = RecipeTypeDefinitionStorage.current();
                otherThreadSeen.set((reg.get("mod", "committed") != null ? "committed" : "none")
                        + ":" + (reg.get("mod", "draft_type") != null ? "draft" : "none"));
            });
            other.start();
            try {
                other.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
            return otherThreadSeen.get();
        });

        assertEquals("committed:none", observedOnOtherThread,
                "thread-local draft must not leak to other threads");
        assertNotNull(RecipeTypeDefinitionStorage.current().get("mod", "committed"),
                "committed script layer must remain intact when draft exits without replaceScript");
        assertNull(RecipeTypeDefinitionStorage.current().get("mod", "draft_type"));

        RuntimeException boom = assertThrows(RuntimeException.class, () -> RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeTypeDefinitionStorage.updateScriptDraft(
                    RecipeTypeDefinitionRegistry.builder().add(def("mod", "aborted")).build());
            assertNotNull(RecipeTypeDefinitionStorage.current().get("mod", "aborted"));
            throw new RuntimeException("simulated reload failure");
        }));
        assertEquals("simulated reload failure", boom.getMessage());
        assertNull(RecipeTypeDefinitionStorage.current().get("mod", "aborted"));
        assertNotNull(RecipeTypeDefinitionStorage.current().get("mod", "committed"));
    }

    @Test
    void nestedScriptDraftsRestoreOuterDraftOnExit() {
        RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeTypeDefinitionStorage.updateScriptDraft(
                    RecipeTypeDefinitionRegistry.builder().add(def("mod", "outer")).build());
            RecipeTypeDefinitionStorage.withScriptDraft(() -> {
                assertNull(RecipeTypeDefinitionStorage.current().get("mod", "outer"));
                RecipeTypeDefinitionStorage.updateScriptDraft(
                        RecipeTypeDefinitionRegistry.builder().add(def("mod", "inner")).build());
                assertNotNull(RecipeTypeDefinitionStorage.current().get("mod", "inner"));
                return null;
            });
            assertNotNull(RecipeTypeDefinitionStorage.current().get("mod", "outer"));
            assertNull(RecipeTypeDefinitionStorage.current().get("mod", "inner"));
            return null;
        });
        assertNull(RecipeTypeDefinitionStorage.current().get("mod", "outer"));
    }

    @Test
    void updateScriptDraftOutsideDraftScopeIsNoOp() {
        RecipeTypeDefinitionStorage.updateScriptDraft(
                RecipeTypeDefinitionRegistry.builder().add(def("mod", "leaked")).build());
        assertNull(RecipeTypeDefinitionStorage.current().get("mod", "leaked"),
                "updateScriptDraft must not mutate committed static state when no draft is active");
    }
}
