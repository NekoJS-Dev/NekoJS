package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.api.plugin.NekoRuntimeAccess;
import com.tkisor.nekojs.api.recipe.RecipeJsonValue;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldKind;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldRole;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionStorage;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.bindings.RecipeSchemaBinding;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.js.type_adapter.RecipeJsonValueAdapter;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/// End-to-end contract tests for `event.registerSchema(...)` running unguarded on every target node
/// (1.21.1, 26.x NeoForge, and 26.x Fabric).
class RecipeEventJSRegisterSchemaTest {

    private IPluginRuntime previousRuntime;

    private static final class EmptyPluginRuntime implements IPluginRuntime {
        @Override public Map<String, Binding> bindings(ScriptType type) { return Map.of(); }
        @Override public Map<String, EventGroup> eventGroups() { return Map.of(); }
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

    @BeforeEach
    void setupRuntimeAndStorage() throws Exception {
        Field field = NekoRuntimeAccess.class.getDeclaredField("runtime");
        field.setAccessible(true);
        previousRuntime = (IPluginRuntime) field.get(null);
        NekoRuntimeAccess.set(new EmptyPluginRuntime());
        resetStorage();
    }

    @AfterEach
    void teardownRuntimeAndStorage() throws Exception {
        resetStorage();
        Field field = NekoRuntimeAccess.class.getDeclaredField("runtime");
        field.setAccessible(true);
        field.set(null, previousRuntime);
    }

    private static void resetStorage() {
        RecipeTypeDefinitionStorage.setAutoDiscovered(RecipeTypeDefinitionRegistry.EMPTY);
        RecipeTypeDefinitionStorage.setPluginOverrides(RecipeTypeDefinitionRegistry.EMPTY);
        RecipeTypeDefinitionStorage.replace(RecipeTypeDefinitionRegistry.EMPTY);
        RecipeTypeDefinitionStorage.replaceScript(RecipeTypeDefinitionRegistry.EMPTY);
    }

    private static Context jsContext(RecipeEventJS event) {
        Context ctx = Context.newBuilder("js")
                .allowExperimentalOptions(true)
                .option("js.nashorn-compat", "true")
                .option("js.ecmascript-version", "latest")
                .option("js.foreign-object-prototype", "true")
                .allowHostAccess(new NekoSharedHostAccess(List.of(new RecipeJsonValueAdapter())).get())
                .build();
        ctx.getBindings("js").putMember("event", event);
        ctx.getBindings("js").putMember("RecipeSchema", new RecipeSchemaBinding());
        return ctx;
    }

    private static Throwable unwrap(Throwable failure) {
        return failure instanceof PolyglotException polyglot && polyglot.isHostException()
                ? polyglot.asHostException()
                : failure;
    }

    @Test
    void twoArgAndThreeArgRegisterSchemaEnableBuilderChainingAndCustomPrefix() {
        RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
        try (Context ctx = jsContext(event)) {
            ctx.eval("js", """
                    event.registerSchema('coolmod:crusher', {
                      idPrefix: 'cool_crush',
                      fields: {
                        output: { kind: 'string', role: 'output' },
                        input: { kind: 'string', role: 'input' },
                        time: { kind: 'int', optional: true, default: 100 }
                      },
                      constructors: [['output', 'input'], ['output', 'input', 'time']]
                    });
                    event.recipes.coolmod.crusher('minecraft:cobblestone', 'minecraft:stone').time(250);

                    event.registerSchema('coolmod', 'washer', {
                      id_prefix: 'cool_wash',
                      type: 'coolmod:washing',
                      fields: {
                        product: { path: 'washed_output', kind: 'string', role: 'output' },
                        source: { path: 'dirty_input', kind: 'string', role: 'input' },
                        energy: { kind: 'int', optional: true, default: 50 }
                      }
                    });
                    event.recipes.coolmod.washer({ product: 'minecraft:sand', source: 'minecraft:red_sand' }).energy(80);
                    """);
        }

        assertEquals(2, event.count());
        List<String> ids = List.copyOf(event.ids());
        assertTrue(ids.stream().anyMatch(id -> id.startsWith("nekojs:cool_crush_")), "ids=" + ids);
        assertTrue(ids.stream().anyMatch(id -> id.startsWith("nekojs:cool_wash_")), "ids=" + ids);

        String crushId = ids.stream().filter(id -> id.startsWith("nekojs:cool_crush_")).findFirst().orElseThrow();
        JsonObject crushJson = JsonParser.parseString(event.getJson(crushId)).getAsJsonObject();
        assertEquals("coolmod:crusher", crushJson.get("type").getAsString());
        assertEquals("minecraft:cobblestone", crushJson.get("output").getAsString());
        assertEquals("minecraft:stone", crushJson.get("input").getAsString());
        assertEquals(250, crushJson.get("time").getAsInt());

        String washId = ids.stream().filter(id -> id.startsWith("nekojs:cool_wash_")).findFirst().orElseThrow();
        JsonObject washJson = JsonParser.parseString(event.getJson(washId)).getAsJsonObject();
        assertEquals("coolmod:washing", washJson.get("type").getAsString());
        assertEquals("minecraft:sand", washJson.get("washed_output").getAsString());
        assertEquals("minecraft:red_sand", washJson.get("dirty_input").getAsString());
        assertEquals(80, washJson.get("energy").getAsInt());
    }

    @Test
    void namespaceProxyCachedBeforeRegisterSchemaStillResolvesNewSchema() {
        RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
        try (Context ctx = jsContext(event)) {
            ctx.eval("js", """
                    const ns = event.recipes.coolmod;
                    if (event.recipes.hasType('coolmod', 'crusher')) {
                      throw new Error('schema should not exist before registration');
                    }
                    event.registerSchema('coolmod:crusher', {
                      fields: {
                        output: { kind: 'string' },
                        input: { kind: 'string' },
                        ticks: { kind: 'int', optional: true, default: 40 }
                      },
                      constructors: [['output', 'input']]
                    });
                    ns.crusher('minecraft:gravel', 'minecraft:cobblestone').ticks(90).id('coolmod:cached_ns_recipe');
                    """);
        }

        JsonObject json = JsonParser.parseString(event.getJson("coolmod:cached_ns_recipe")).getAsJsonObject();
        assertEquals("coolmod:crusher", json.get("type").getAsString());
        assertEquals("minecraft:gravel", json.get("output").getAsString());
        assertEquals("minecraft:cobblestone", json.get("input").getAsString());
        assertEquals(90, json.get("ticks").getAsInt());
    }

    @Test
    void multiListenerFlowPropagatesSchemaToBuildersRoleKeysAndRecipeSchemaDescribeInsideDraft() {
        RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
            try (Context ctx = jsContext(event)) {
                // Listener 1 registers schema with custom paths and explicit input/output roles.
                ctx.eval("js", """
                        event.registerSchema('coolmod:crusher', {
                          type: 'coolmod:crushing_v2',
                          fields: {
                            product: { path: 'nested.powder_out', kind: 'json', role: 'output' },
                            raw: { path: 'nested.feedstock_in', kind: 'json', role: 'input' },
                            duration: { kind: 'int', optional: true, default: 60 }
                          },
                          constructors: [['product', 'raw']]
                        });
                        """);

                // Listener 2 builds a recipe, inspects RecipeSchema.describe, and verifies event.recipes introspection.
                ctx.eval("js", """
                        event.recipes.coolmod.crusher({ id: 'minecraft:iron_ingot' }, { item: 'minecraft:stone' })
                          .id('coolmod:multi_listener_recipe');
                        const info = RecipeSchema.describe('coolmod', 'crusher');
                        if (!info.exists || info.type !== 'coolmod:crushing_v2') {
                          throw new Error('RecipeSchema.describe did not observe active script draft: ' + JSON.stringify(info));
                        }
                        if (!event.recipes.hasType('coolmod', 'crusher')) {
                          throw new Error('event.recipes.hasType did not observe registered schema');
                        }
                        """);
            }

            JsonObject json = JsonParser.parseString(event.getJson("coolmod:multi_listener_recipe")).getAsJsonObject();
            Set<String> inputKeys = event.inputKeysFor(json);
            Set<String> outputKeys = event.outputKeysFor(json);
            assertTrue(inputKeys.contains("feedstock_in"), "custom input path key missing: " + inputKeys);
            assertTrue(outputKeys.contains("powder_out"), "custom output path key missing: " + outputKeys);
            return null;
        });
    }

    @Test
    void replaceInputAndOutputFollowCustomPathsAndRolesWhenRegistriesAreAvailable() {
        Assumptions.assumeTrue(VanillaRegistryProbe.available(),
                "Real Ingredient/ItemStack codec replacement requires bootstrapped vanilla registries");
        RegistryAccess registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);

        RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeEventJS event = new RecipeEventJS(new HashMap<>(), registries, RecipeTypeDefinitionStorage.nonScript());
            event.registerSchema("coolmod:crusher", new RecipeJsonValue(JsonParser.parseString("""
                    {
                      "type": "coolmod:crushing_live",
                      "fields": {
                        "raw": { "path": "feedstock_slot", "kind": "ingredient", "role": "input" },
                        "product": { "path": "powder_slot", "kind": "item_stack", "role": "output" }
                      }
                    }
                    """)));

            JsonObject recipe = new JsonObject();
            recipe.addProperty("type", "coolmod:crushing_live");
            recipe.add("feedstock_slot", event.serializeIngredient(Ingredient.of(Items.STONE)));
            recipe.add("powder_slot", event.serializeResult(new ItemStack(Items.IRON_INGOT, 3)));
            event.setJson("coolmod:live_replace", recipe.toString());

            event.replaceInput(null, Ingredient.of(Items.STONE), Ingredient.of(Items.DIAMOND));
            event.replaceOutput(null, Ingredient.of(Items.IRON_INGOT), new ItemStack(Items.GOLD_INGOT));

            JsonObject updated = JsonParser.parseString(event.getJson("coolmod:live_replace")).getAsJsonObject();
            assertTrue(updated.get("feedstock_slot").toString().contains("minecraft:diamond"),
                    "expected input replaced at custom path: " + updated);
            assertTrue(updated.get("powder_slot").toString().contains("minecraft:gold_ingot"),
                    "expected output replaced at custom path: " + updated);
            assertEquals(3, updated.getAsJsonObject("powder_slot").get("count").getAsInt(),
                    "output count should be preserved");
            return null;
        });
    }

    @Test
    void scriptSchemaOverridesLowerLayersAndLaterRegisterSchemaOverridesEarlierOne() {
        RecipeTypeDefinition lower = new RecipeTypeDefinition(
                "coolmod", "crusher", "coolmod:crusher", "lower_prefix",
                List.of(List.of("legacy")),
                Map.of("legacy", new RecipeFieldDefinition(
                        "legacy", "legacy", RecipeFieldKind.STRING, false, false, null, RecipeFieldRole.OTHER)),
                List.of());
        RecipeTypeDefinitionStorage.setAutoDiscovered(RecipeTypeDefinitionRegistry.builder().add(lower).build());
        RecipeTypeDefinitionStorage.setPluginOverrides(RecipeTypeDefinitionRegistry.builder().add(lower).build());
        RecipeTypeDefinitionStorage.replace(RecipeTypeDefinitionRegistry.builder().add(lower).build());

        RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
        try (Context ctx = jsContext(event)) {
            ctx.eval("js", """
                    event.registerSchema('coolmod:crusher', {
                      idPrefix: 'script_v1',
                      fields: { first: { kind: 'string' } }
                    });
                    event.registerSchema('coolmod:crusher', {
                      idPrefix: 'script_v2',
                      fields: { second: { kind: 'string' } }
                    });
                    event.recipes.coolmod.crusher('ok');
                    """);
        }

        assertEquals("script_v2", event.getRecipeTypeDefinitions().get("coolmod", "crusher").prefix());
        assertEquals("script_v2", event.getScriptRecipeTypeDefinitions().get("coolmod", "crusher").prefix());
        String id = event.ids().iterator().next();
        assertTrue(id.startsWith("nekojs:script_v2_"), id);
        assertEquals("ok", JsonParser.parseString(event.getJson(id)).getAsJsonObject().get("second").getAsString());
    }

    @Test
    void interleavedRegistrationsKeepOrderedSnapshotsIsolated() {
        var event = new RecipeEventJS(Map.of(), null);
        var initial = new RecipeJsonValue(JsonParser.parseString("{\"fields\":{\"first\":{}}}"));
        event.registerSchema("z:washer", initial);
        var previous = event.getScriptRecipeTypeDefinitions();
        event.registerSchema("a:washer", initial);
        event.registerSchema("z:crusher", initial);
        event.registerSchema("z:washer", new RecipeJsonValue(JsonParser.parseString("{\"fields\":{\"second\":{}}}")));

        assertEquals(List.of("z"), List.copyOf(previous.namespaces()));
        assertEquals(List.of("washer"), List.copyOf(previous.types("z")));
        assertTrue(previous.get("z", "washer").fields().containsKey("first"));
        assertThrows(UnsupportedOperationException.class, () -> previous.types("z").clear());
        var current = event.getScriptRecipeTypeDefinitions();
        assertEquals(List.of("z", "a"), List.copyOf(current.namespaces()));
        assertEquals(List.of("washer", "crusher"), List.copyOf(current.types("z")));
        assertTrue(current.get("z", "washer").fields().containsKey("second"));
        assertTrue(current.get("a", "washer").fields().containsKey("first"));
        assertTrue(event.getRecipes().hasType("z", "crusher"));
        assertFalse(event.getRecipes().hasType("a", "crusher"));
        assertFalse(event.getRecipes().hasType("missing", null));
    }

    @Test
    void rollbackLeavesPreviousCommitIntactAndReloadWithoutRegistrationsClearsScriptSchemas() {
        RecipeTypeDefinition base = new RecipeTypeDefinition(
                "basemod", "press", "basemod:press", "base_press",
                List.of(List.of("a")),
                Map.of("a", new RecipeFieldDefinition(
                        "a", "a", RecipeFieldKind.STRING, false, false, null, RecipeFieldRole.OTHER)),
                List.of());
        RecipeTypeDefinitionStorage.setAutoDiscovered(RecipeTypeDefinitionRegistry.builder().add(base).build());

        // Reload 1 commits a script schema.
        RecipeTypeDefinitionRegistry reload1 = RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
            event.registerSchema("coolmod:crusher", new RecipeJsonValue(JsonParser.parseString(
                    "{\"idPrefix\":\"v1\",\"fields\":{\"x\":{\"kind\":\"string\"}}}")));
            return event.getScriptRecipeTypeDefinitions();
        });
        RecipeTypeDefinitionStorage.replaceScript(reload1);
        assertEquals("v1", RecipeTypeDefinitionStorage.current().get("coolmod", "crusher").prefix());

        // Reload 2 throws mid-run -> committed storage must remain at v1.
        assertThrows(IllegalStateException.class, () -> RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
            event.registerSchema("coolmod:crusher", new RecipeJsonValue(JsonParser.parseString(
                    "{\"idPrefix\":\"v2_failed\",\"fields\":{\"x\":{\"kind\":\"string\"}}}")));
            assertEquals("v2_failed", RecipeTypeDefinitionStorage.current().get("coolmod", "crusher").prefix());
            throw new IllegalStateException("script failure");
        }));
        assertEquals("v1", RecipeTypeDefinitionStorage.current().get("coolmod", "crusher").prefix());

        // Reload 3 registers zero schemas -> script schemas are cleared, lower layers remain intact.
        RecipeTypeDefinitionRegistry reload3 = RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
            assertNull(event.getRecipeTypeDefinitions().get("coolmod", "crusher"),
                    "removed script schema must not leak into a new reload");
            return event.getScriptRecipeTypeDefinitions();
        });
        RecipeTypeDefinitionStorage.replaceScript(reload3);
        assertNull(RecipeTypeDefinitionStorage.current().get("coolmod", "crusher"));
        assertNotNull(RecipeTypeDefinitionStorage.current().get("basemod", "press"));
    }

    @Test
    void validationErrorsThrowNeko5210AndDoNotMutateEventOrDraftState() {
        RecipeTypeDefinitionStorage.withScriptDraft(() -> {
            RecipeEventJS event = new RecipeEventJS(new HashMap<>(), null, RecipeTypeDefinitionStorage.nonScript());
            event.registerSchema("coolmod:valid", new RecipeJsonValue(JsonParser.parseString(
                    "{\"fields\":{\"item\":{\"kind\":\"string\"}}}")));

            List<String> invalidCalls = List.of(
                    "event.registerSchema('missing_colon', { fields: { a: { kind: 'string' } } })",
                    "event.registerSchema(':crusher', { fields: { a: { kind: 'string' } } })",
                    "event.registerSchema('coolmod:', { fields: { a: { kind: 'string' } } })",
                    "event.registerSchema('a:b:c', { fields: { a: { kind: 'string' } } })",
                    "event.registerSchema('', 'crusher', { fields: { a: { kind: 'string' } } })",
                    "event.registerSchema('coolmod', '  ', { fields: { a: { kind: 'string' } } })",
                    "event.registerSchema('coolmod:bad_null', null)",
                    "event.registerSchema('coolmod:bad_arr', [1, 2, 3])",
                    "event.registerSchema('coolmod:bad_prim', 'hello')",
                    "event.registerSchema('coolmod:empty_fields', { fields: {} })",
                    "event.registerSchema('coolmod:bad_kind', { fields: { a: { kind: 'plasma_cannon' } } })",
                    "event.registerSchema('coolmod:bad_ctor', { fields: { a: { kind: 'string' } }, constructors: [['nope']] })"
            );

            try (Context ctx = jsContext(event)) {
                for (String call : invalidCalls) {
                    Throwable thrown = unwrap(assertThrows(RuntimeException.class,
                            () -> ctx.eval("js", call), "expected rejection for: " + call));
                    assertInstanceOf(IllegalArgumentException.class, thrown,
                            "expected IllegalArgumentException for " + call + " but got " + thrown);
                    assertTrue(thrown.getMessage().contains("[NEKO-5210]"),
                            "expected [NEKO-5210] for " + call + " but got: " + thrown.getMessage());
                }
            }

            // Existing valid schema untouched; no invalid schema leaked into event or draft.
            assertEquals(Set.of("valid"), event.getScriptRecipeTypeDefinitions().types("coolmod"));
            assertEquals(Set.of("valid"), RecipeTypeDefinitionStorage.current().types("coolmod"));
            return null;
        });
    }

    @Test
    void recipeManagerMixinTwinsUseNonScriptDraftAndReplaceScript() throws IOException {
        Path repoRoot = locateRepoRoot();
        for (String relative : List.of(
                "src/main/java/com/tkisor/nekojs/mixin/RecipeManagerMixin.java",
                "versions/1.21.1/src/main/java/com/tkisor/nekojs/mixin/RecipeManagerMixin.java")) {
            String source = stripComments(Files.readString(repoRoot.resolve(relative), StandardCharsets.UTF_8));
            assertEquals(0, countOccurrences(source, "RecipeTypeDefinitionStorage.current()"),
                    relative + " must seed RecipeEventJS from nonScript(), never current()");
            assertEquals(2, countOccurrences(source, "RecipeTypeDefinitionStorage.nonScript()"),
                    relative + " must seed both applyDraftChecked and prepareScriptReplay from nonScript()");
            assertEquals(2, countOccurrences(source, "RecipeTypeDefinitionStorage.withScriptDraft("),
                    relative + " must wrap both applyScriptsChecked and prepareScriptReplay in withScriptDraft");
            assertEquals(2, countOccurrences(source, "RecipeTypeDefinitionStorage.replaceScript(eventJS.getScriptRecipeTypeDefinitions())"),
                    relative + " must commit script schemas on both applyDraftChecked and prepareScriptReplay publish");
        }
    }

    private static Path locateRepoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(dir.resolve("src"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("Cannot locate repo root from " + Path.of("").toAbsolutePath());
    }

    private static String stripComments(String content) {
        StringBuilder out = new StringBuilder();
        for (String line : content.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) continue;
            out.append(line).append('\n');
        }
        return out.toString();
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        for (int idx = haystack.indexOf(needle); idx >= 0; idx = haystack.indexOf(needle, idx + 1)) {
            count++;
        }
        return count;
    }
}
