package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.api.plugin.PluginLifecycleRegister;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleRegister;
import com.tkisor.nekojs.api.recipe.RecipeSchemaRegister;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionStorage;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// [NekoPluginBootstrap#bootstrap] exposes plugin modules via [NekoPluginRuntime#scriptModules()]
/// and schemas via [RecipeTypeDefinitionStorage]. [LifecyclePoint] and [RecipeLifecyclePoint]
/// register each convenience callback once, even when a registration hook overrides the
/// default with or without calling `super`.
class NekoPluginBootstrapHookDeliveryTest {

    /// Publication must preserve this schema's identity.
    private static final RecipeTypeDefinition SMOKE_SCHEMA = new RecipeTypeDefinition(
            "smoke", "machine", "smoke:machine", "smoke_machine",
            List.of(List.of("output")), Map.of(), List.of());

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void resetGlobals() throws Exception {
        // Bootstrap rejects a second registry in the same JVM.
        Field probeInstance = ProbeBackendRegistry.class.getDeclaredField("INSTANCE");
        probeInstance.setAccessible(true);
        probeInstance.set(null, null);

        // Reset every layer because the assertions read the merged view.
        for (String layer : List.of("autoDiscovered", "pluginOverrides", "dataDriven", "scriptSchemas")) {
            storageField(layer).set(null, RecipeTypeDefinitionRegistry.EMPTY);
        }
    }

    @AfterEach
    void resetStorageLayers() throws Exception {
        for (String layer : List.of("autoDiscovered", "pluginOverrides", "dataDriven", "scriptSchemas")) {
            storageField(layer).set(null, RecipeTypeDefinitionRegistry.EMPTY);
        }
    }

    private static Field storageField(String name) throws NoSuchFieldException {
        Field f = RecipeTypeDefinitionStorage.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test
    void registerScriptModulesDeliversModuleToRuntime() {
        RecordingPlugin plugin = new RecordingPlugin();

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(plugin), new ScriptPropertyRegistry.Impl());

        assertTrue(plugin.calls.contains("registerScriptModules"),
                "The script module point must invoke registerScriptModules");
        assertEquals("module.exports = 'hello'", runtime.moduleCatalog().module("smoke:hello").module().source(),
                "A registered module must be available to the runtime");
    }

    @Test
    void registerRecipeSchemasPublishesOverrideIntoDefinitionStorage() {
        RecordingPlugin plugin = new RecordingPlugin();

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(List.of(plugin), new ScriptPropertyRegistry.Impl());

        assertTrue(plugin.calls.contains("registerRecipeSchemas"),
                "nekojs:recipe_schemas 扩展点必须调用插件的 registerRecipeSchemas");
        assertSame(SMOKE_SCHEMA, runtime.recipeSchemaOverrides().get("smoke").get("machine"),
                "runtime 快照必须能直接取回插件注册的 schema（recipeSchemaOverrides() 访问器）");
        assertSame(SMOKE_SCHEMA, RecipeTypeDefinitionStorage.current().get("smoke", "machine"),
                "插件注册的 schema 必须经 publishRecipeSchemaOverrides 发布到 RecipeTypeDefinitionStorage");
    }

    @Test
    void registerRecipeSchemasRejectsMismatchedOuterKeyAndSchemaKey() {
        NekoJSPlugin badNamespace = new NekoJSPlugin() {
            @Override
            public void registerRecipeSchemas(RecipeSchemaRegister registry) {
                registry.register("other", "machine", SMOKE_SCHEMA);
            }
        };
        IllegalArgumentException nsError = assertThrows(IllegalArgumentException.class,
                () -> NekoPluginBootstrap.bootstrap(List.of(badNamespace), new ScriptPropertyRegistry.Impl()),
                "mismatched namespace between register key and schema definition must fail fast");
        assertTrue(nsError.getMessage().contains("other:machine") && nsError.getMessage().contains("smoke:machine"),
                "error message should report both registered key and schema key: " + nsError.getMessage());

        NekoJSPlugin badType = new NekoJSPlugin() {
            @Override
            public void registerRecipeSchemas(RecipeSchemaRegister registry) {
                registry.register("smoke", "other_type", SMOKE_SCHEMA);
            }
        };
        IllegalArgumentException typeError = assertThrows(IllegalArgumentException.class,
                () -> NekoPluginBootstrap.bootstrap(List.of(badType), new ScriptPropertyRegistry.Impl()),
                "mismatched type between register key and schema definition must fail fast");
        assertTrue(typeError.getMessage().contains("smoke:other_type") && typeError.getMessage().contains("smoke:machine"),
                "error message should report both registered key and schema key: " + typeError.getMessage());
    }

    @Test
    void emptyRecipeSchemaBootstrapClearsPreviousPluginOverridesLayer() {
        NekoPluginBootstrap.bootstrap(List.of(new RecordingPlugin()), new ScriptPropertyRegistry.Impl());
        assertSame(SMOKE_SCHEMA, RecipeTypeDefinitionStorage.current().get("smoke", "machine"),
                "first bootstrap must publish plugin schema override");

        NekoPluginBootstrap.bootstrap(List.of(), new ScriptPropertyRegistry.Impl());
        assertNull(RecipeTypeDefinitionStorage.current().get("smoke", "machine"),
                "subsequent bootstrap with no plugin recipe schemas must clear stale plugin overrides");
    }

    @Test
    void lifecycleConvenienceHooksAreCollectedAtBootstrapAndFiredByRuntime() {
        RecordingPlugin plugin = new RecordingPlugin();

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(plugin), new ScriptPropertyRegistry.Impl());

        // The collection phase only calls the registration hooks. The five lifecycle convenience
        // methods are collected as method references and do not fire during bootstrap.
        assertEquals(List.of("registerRecipeSchemas", "registerScriptModules"), plugin.calls,
                "bootstrap 阶段不应触发生命周期便捷方法");

        runtime.fireInit();
        runtime.fireInitStartup();
        runtime.fireAfterInit();
        runtime.fireBeforeScriptsLoaded(ScriptType.SERVER);
        runtime.fireAfterScriptsLoaded(ScriptType.CLIENT);

        assertEquals(List.of(
                "registerRecipeSchemas",
                "registerScriptModules",
                "init",
                "initStartup",
                "afterInit",
                "beforeScriptsLoaded:server",
                "afterScriptsLoaded:client"), plugin.calls,
                "All five lifecycle fire entrypoints must invoke the convenience callbacks collected by LifecyclePoint in order");
    }

    @Test
    void overridingRegisterLifecycleHooksWithoutOrWithSuperKeepsConvenienceHooksOnce() {
        List<String> withoutSuperCalls = new ArrayList<>();
        NekoJSPlugin withoutSuper = new NekoJSPlugin() {
            @Override
            public void registerLifecycleHooks(PluginLifecycleRegister registry) {
                registry.onInit(() -> withoutSuperCalls.add("extra-init"));
            }

            @Override
            public void registerRecipeLifecycleHooks(RecipeLifecycleRegister registry) {
                registry.beforeRecipeLoading(ctx -> withoutSuperCalls.add("extra-beforeRecipeLoading"));
            }

            @Override
            public void init() {
                withoutSuperCalls.add("convenience-init");
            }

            @Override
            public void beforeRecipeLoading(RecipeLifecycleContext context) {
                withoutSuperCalls.add("convenience-beforeRecipeLoading");
            }
        };

        List<String> withSuperCalls = new ArrayList<>();
        NekoJSPlugin withSuper = new NekoJSPlugin() {
            @Override
            public void registerLifecycleHooks(PluginLifecycleRegister registry) {
                NekoJSPlugin.super.registerLifecycleHooks(registry);
                registry.onInit(() -> withSuperCalls.add("extra-init"));
            }

            @Override
            public void registerRecipeLifecycleHooks(RecipeLifecycleRegister registry) {
                NekoJSPlugin.super.registerRecipeLifecycleHooks(registry);
                registry.afterRecipes(ctx -> withSuperCalls.add("extra-afterRecipes"));
            }

            @Override
            public void init() {
                withSuperCalls.add("convenience-init");
            }

            @Override
            public void afterRecipes(RecipeLifecycleContext context) {
                withSuperCalls.add("convenience-afterRecipes");
            }
        };

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(withoutSuper, withSuper), new ScriptPropertyRegistry.Impl());
        RecipeLifecycleContext dummyContext = new RecipeLifecycleContext() {
            @Override public Set<String> ids() { return Set.of(); }
            @Override public int count() { return 0; }
            @Override public boolean exists(String id) { return false; }
            @Override public String getJson(String id) { return null; }
            @Override public void setJson(String id, String json) {}
            @Override public void removeById(String id) {}
            @Override public String dump() { return ""; }
            @Override public void print() {}
        };

        runtime.fireInit();
        runtime.beforeRecipeLoading(dummyContext);
        runtime.afterRecipes(dummyContext);

        assertEquals(List.of(
                "convenience-init",
                "extra-init",
                "convenience-beforeRecipeLoading",
                "extra-beforeRecipeLoading"), withoutSuperCalls,
                "Overriding registerLifecycleHooks/registerRecipeLifecycleHooks without calling super must still invoke convenience callbacks once");
        assertEquals(List.of(
                "convenience-init",
                "extra-init",
                "convenience-afterRecipes",
                "extra-afterRecipes"), withSuperCalls,
                "Calling super in registerLifecycleHooks/registerRecipeLifecycleHooks must not register convenience callbacks twice");
    }

    @Test
    void failingLifecycleHookIsIsolatedAndDoesNotBlockLaterPlugins() {
        RecordingPlugin recording = new RecordingPlugin();

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(new ThrowingLifecyclePlugin(), recording), new ScriptPropertyRegistry.Impl());

        assertDoesNotThrow(runtime::fireInit, "单个插件生命周期钩子异常应被隔离");
        assertDoesNotThrow(() -> runtime.fireBeforeScriptsLoaded(ScriptType.STARTUP),
                "单个插件生命周期钩子异常应被隔离");
        assertTrue(recording.calls.contains("init"), "前序插件 init 抛异常不应中断后续插件");
        assertTrue(recording.calls.contains("beforeScriptsLoaded:startup"),
                "前序插件 beforeScriptsLoaded 抛异常不应中断后续插件");
    }

    /// Records collection and lifecycle calls in delivery order.
    private static final class RecordingPlugin implements NekoJSPlugin, ScriptModulesPoint.Contributor, RecipeSchemasPoint.Contributor, LifecyclePoint.Contributor, RecipeLifecyclePoint.Contributor {
        final List<String> calls = new ArrayList<>();

        @Override
        public void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
            new NekoCommonBuiltinPlugin().registerScriptCompilers(registrar);
        }

        @Override
        public void registerScriptModules(ScriptModuleRegistrar registry) {
            calls.add("registerScriptModules");
            registry.register(ScriptModule.builder("smoke:hello").source("fixture.js", "module.exports = 'hello'")
                    .format(ScriptModule.Format.COMMON_JS).build());
        }

        @Override
        public void registerRecipeSchemas(RecipeSchemaRegister registry) {
            calls.add("registerRecipeSchemas");
            registry.register("smoke", "machine", SMOKE_SCHEMA);
        }

        @Override
        public void init() {
            calls.add("init");
        }

        @Override
        public void initStartup() {
            calls.add("initStartup");
        }

        @Override
        public void afterInit() {
            calls.add("afterInit");
        }

        @Override
        public void beforeScriptsLoaded(ScriptType type) {
            calls.add("beforeScriptsLoaded:" + type.name);
        }

        @Override
        public void afterScriptsLoaded(ScriptType type) {
            calls.add("afterScriptsLoaded:" + type.name);
        }
    }

    /** Throws from init and beforeScriptsLoaded to test how the fire entry points isolate
     * exceptions. */
    private static final class ThrowingLifecyclePlugin implements NekoJSPlugin, LifecyclePoint.Contributor {
        @Override
        public void init() {
            throw new IllegalStateException("boom-init");
        }

        @Override
        public void beforeScriptsLoaded(ScriptType type) {
            throw new IllegalStateException("boom-beforeScriptsLoaded");
        }
    }
}
