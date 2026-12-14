package com.tkisor.nekojs.bindings.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.tkisor.nekojs.SourceTrace.code;
import static com.tkisor.nekojs.SourceTrace.codeLines;
import static com.tkisor.nekojs.SourceTrace.count;
import static com.tkisor.nekojs.SourceTrace.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks source code for recipe phase ordering, the shared data generation entry
/// point and JEI-only viewer registration. These checks do not run a game reload.
class Ticket23RecipeDataPhaseTraceTest {

    // -------------------------------------------------- afterRecipes ordering

    @Test
    void afterRecipesFiresOnlyAfterTheParsedBatchIsCommitted_26x() {
        String mixin = code("src/main/java/com/tkisor/nekojs/mixin/RecipeManagerMixin.java");
        assertAfterRecipesPostCommit(mixin, "nekojs$createRecipeMap(newHolders)");
    }

    @Test
    void afterRecipesFiresOnlyAfterTheParsedBatchIsCommitted_1211() {
        String mixin = code("versions/1.21.1/src/main/java/com/tkisor/nekojs/mixin/RecipeManagerMixin.java");
        assertAfterRecipesPostCommit(mixin, "replaceRecipes(newHolders)");
    }

    private static void assertAfterRecipesPostCommit(String mixin, String commitMarker) {
        int commit = mixin.indexOf(commitMarker);
        int recipes = mixin.indexOf("ServerEvents.RECIPES.postChecked(eventJS)");
        int afterScript = mixin.indexOf("ServerEvents.AFTER_RECIPES.postChecked(eventJS)");
        int afterHook = mixin.indexOf(".afterRecipes(eventJS)");

        assertTrue(commit >= 0, "recipe batch commit point disappeared: " + commitMarker);
        assertTrue(recipes >= 0 && recipes < commit,
                "recipes must fire before the commit (modification phase)");
        assertTrue(afterScript >= 0 && afterScript > commit,
                "afterRecipes script event must fire only after the batch is committed");
        assertTrue(afterHook >= 0 && afterHook > commit,
                "afterRecipes plugin lifecycle hook must fire only after the batch is committed");
        assertEquals(1, count(mixin, "AFTER_RECIPES.post"),
                "afterRecipes must be posted exactly once per lifecycle pass");
        assertEquals(1, count(mixin, "afterRecipes(eventJS)"),
                "the plugin afterRecipes hook must be invoked exactly once per lifecycle pass");
    }

    @Test
    void recipeLifecycleNeverTouchesTheGenerateDataPipeline() {
        String mixin26 = code("src/main/java/com/tkisor/nekojs/mixin/RecipeManagerMixin.java");
        String mixin1211 = code("versions/1.21.1/src/main/java/com/tkisor/nekojs/mixin/RecipeManagerMixin.java");
        for (String mixin : List.of(mixin26, mixin1211)) {
            assertFalse(mixin.contains("GENERATE_DATA"), "recipe lifecycle must not post generateData");
            assertFalse(mixin.contains("DataGeneratorJS"), "recipe lifecycle must not write generated data");
        }
    }

    // ------------------------------------------- one generateData pipeline

    @Test
    void generateDataRunsThroughTheSingleBatchPipeline_26x() {
        assertSinglePipeline(code("src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java"));
    }

    @Test
    void generateDataRunsThroughTheSingleBatchPipeline_1211() {
        assertSinglePipeline(code("versions/1.21.1/src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java"));
    }

    private static void assertSinglePipeline(String listener) {
        assertEquals(1, count(listener, "PluginGenerationHooks.runGenerateData"),
                "the reload listener must run generateData through the single shared batch path");
        assertEquals(1, count(listener, "GENERATE_DATA.post"),
                "the script event is posted exactly once, inside the shared batch path");
        assertEquals(0, count(listener, "new DataGeneratorJS"),
                "no listener-side generator construction: no second direct-write pipeline");
        assertEquals(0, count(listener, "fireGenerateData"),
                "the plugin hook fires only inside the shared batch path");
        assertTrue(listener.contains("\"after_mods\""),
                "the stage key of the script dispatch and the batch must stay aligned");
    }

    @Test
    void lootTablesPhasePrecedesGenerateDataInBothReloadListeners() {
        String listener26 = code("src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java");
        String listener1211 = code("versions/1.21.1/src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java");
        for (String listener : List.of(listener26, listener1211)) {
            assertEquals(1, count(listener, "LootTableEdits.collect("));
            int batch = listener.indexOf("LootTableEdits.collect(");
            int direct = listener.indexOf("ServerEvents.LOOT_TABLES.post(event)");
            int prepared = listener.indexOf("pending.dispatch(ServerEvents.LOOT_TABLES, event, null)");
            int data = listener.indexOf("postGenerateData(pending)");
            assertTrue(batch < direct && direct < data && batch < prepared && prepared < data,
                    "both direct and prepared dispatch start with a fresh loot batch before generateData");
        }
    }

    // ---------------------------- recipe viewer registered only behind the JEI gate

    @Test
    void viewerSurfaceIsRegisteredOnlyThroughTheJeiGatedPlugin() {
        String gated = code("src/main/java/com/tkisor/nekojs/integration/jei/RecipeViewerEventsPlugin.java");
        assertTrue(gated.contains("@RegisterNekoJSPlugin(clientOnly = true, requiredMods = {\"jei\", \"neoforge\"})"),
                "the viewer event group is registered only on NeoForge clients with JEI loaded");
        assertEquals(1, count(gated, "registry.register(RecipeViewerEvents.GROUP)"),
                "exactly one registration of the viewer group");
    }

    @Test
    void viewerBusesArePostedOnlyByTheJeiPluginBehindTheNeoforgeGuard() {
        String jeiPluginSource = read("src/main/java/com/tkisor/nekojs/integration/jei/RecipeViewerJeiPlugin.java");
        assertTrue(jeiPluginSource.startsWith("//? if neoforge {"),
                "the JEI wiring is NeoForge-only: fabric nodes compile none of it (explicit unavailable)");
        String jeiPlugin = codeLines(jeiPluginSource);
        assertTrue(jeiPlugin.contains("@JeiPlugin"),
                "the poster is a JEI runtime plugin, so buses fire only when JEI is actually present");

        assertEquals(1, count(code("src/main/java/com/tkisor/nekojs/bindings/event/RecipeViewerEvents.java"),
                "EventGroup.of(\"RecipeViewerEvents\")"),
                "the viewer group is declared exactly once (no parallel declaration)");
    }

    // ------------------------------- fabric generateData wiring & viewer gap

    @Test
    void fabricNodesWireGenerateDataThroughSingleBatchAndKeepNoViewerWiring() {
        String fabricServerEvents = code("src/fabric/java/com/tkisor/nekojs/bindings/event/ServerEvents.java");
        assertEquals(1, count(fabricServerEvents, "GROUP.server(\"generateData\""),
                "fabric ServerEvents must declare the generateData bus matching NeoForge");
        for (String forbidden : List.of("RecipeViewerEvents.GROUP", "RecipeViewerEvents.ADD_INFORMATION.post",
                "RecipeViewerEvents.REMOVE_CATEGORIES.post")) {
            assertFalse(fabricServerEvents.contains(forbidden),
                    "Fabric ServerEvents must not register or post viewer events: " + forbidden);
        }
        String fabricBindings = code("src/fabric/java/com/tkisor/nekojs/fabric/event/FabricServerEventBindings.java");
        assertSinglePipeline(fabricBindings);
        assertTrue(fabricBindings.contains("ServerLifecycleEvents.START_DATA_PACK_RELOAD"),
                "fabric generateData must hook Fabric API ServerLifecycleEvents.START_DATA_PACK_RELOAD");
        assertEquals(0, count(fabricBindings, "RecipeViewer"),
                "fabric has no recipe-viewer wiring (capability recorded as unavailable in the ticket 23 report)");
    }
}
