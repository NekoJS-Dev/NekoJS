//? if neoforge {
package com.tkisor.nekojs.client;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.bindings.event.client.ClientEvents;
import com.tkisor.nekojs.client.posteffect.PostEffectDomainOwner;
import com.tkisor.nekojs.client.posteffect.PostEffectManager;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import graal.graalvm.polyglot.Engine;
import net.minecraft.resources.Identifier;
import net.neoforged.fml.event.lifecycle.FMLConstructModEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies that [NekoJSClient#onClientSetup] loads CLIENT scripts and invokes
/// [PostEffectDomainOwner#applyInitialPlan()] on both 26.x and 1.21.1 NeoForge nodes.
class NekoJSClientSetupTest {

    private Engine engine;
    private NekoRuntimeRoot root;
    private PostEffectDomainOwner owner;

    @BeforeAll
    static void initPlatform() throws Exception {
        java.lang.reflect.Field instance = com.tkisor.nekojs.platform.Platform.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        if (instance.get(null) == null) {
            Path gameDir = com.tkisor.nekojs.TestGameDirs.unique("nekojs-client-setup");
            gameDir.toFile().mkdirs();
            com.tkisor.nekojs.platform.Platform.init(new com.tkisor.nekojs.platform.IPlatform() {
                @Override public boolean isClient() { return true; }
                @Override public boolean isDevelopment() { return true; }
                @Override public String getMcVersion() { return "0.0.0"; }
                @Override public Path getGameDir() { return gameDir; }
                @Override public Map<String, com.tkisor.nekojs.platform.IModInfo> getMods() { return Map.of(); }
                @Override public com.tkisor.nekojs.platform.IModInfo getInfo(String modID) { return null; }
                @Override public Set<com.tkisor.nekojs.platform.PlatformCapability> capabilities() { return Set.of(); }
                @Override public String getLoaderId() { return "test"; }
                @Override public String getLoaderVersion() { return "0"; }
            });
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        clearClientScripts();
        resetDeclarations();

        Map<String, EventGroup> groups = new LinkedHashMap<>();
        groups.put("ClientEvents", ClientEvents.GROUP);
        var bridge = new com.tkisor.nekojs.core.DefaultScriptEventBridge(null);
        var pluginRuntime = new StubPluginRuntime(groups);
        bridge.setPluginRuntime(pluginRuntime);

        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, false, true);
        DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
        engine = Engine.newBuilder().build();
        NekoCoreContext core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
        ScriptCompilerRegistry compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        var cache = com.tkisor.nekojs.testfixture.NekoModuleTestFixtures.newCache(paths, compilers, config);
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(core, paths, compilers, pluginRuntime, cache);

        owner = new PostEffectDomainOwner();
        root = new NekoRuntimeRoot(core, pluginRuntime, bridge, newPropertyRegistry(), sandboxFactory, cache);
        root.registerDomainCollector(owner);
        root.createScriptManager(ScriptType.CLIENT);
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            ClientEvents.GROUP.clearListeners(ScriptType.CLIENT);
            if (root != null) {
                root.closeSilently();
                root = null;
            }
        } finally {
            if (engine != null) {
                engine.close();
                engine = null;
            }
            resetDeclarations();
            clearClientScripts();
        }
    }

    private static String chainJson(String shaderOrProgram) {
//? if >=26 {
        return com.tkisor.nekojs.core.posteffect.PostEffectChainJson
                .simpleBlitChainModern(shaderOrProgram, null);
//?} else {
        /*return com.tkisor.nekojs.core.posteffect.PostEffectChainJson
                .simpleBlitChainLegacy(shaderOrProgram);
*///?}
    }

    @Test
    void onClientSetupLoadsClientScriptsAndAppliesInitialPostEffectPlan() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.CLIENT);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("setup_fx.js"), """
                const { ClientEvents } = require('nekojs:event/versioned');
                ClientEvents.postEffects(event => event.register('nekojs:setup_gray', { chainJson: '%s' }))
                """.formatted(chainJson("minecraft:post/invert")));
        root.scriptManagerOf(ScriptType.CLIENT).discoverScripts();

        FMLConstructModEvent immediateEvent = new FMLConstructModEvent(null, null) {
            @Override
            public CompletableFuture<Void> enqueueWork(Runnable work) {
                work.run();
                return CompletableFuture.completedFuture(null);
            }
        };

        NekoJSClient.onClientSetup(immediateEvent, root);

        assertEquals(PostEffectDomainOwner.Outcome.APPLIED, owner.lastDiagnostics().outcome(),
                "onClientSetup must invoke PostEffectDomainOwner.applyInitialPlan() after loading CLIENT scripts");
        assertTrue(owner.hasActiveDefinition(Identifier.parse("nekojs:setup_gray")),
                "initial post-effect declaration must be active after onClientSetup");
        assertTrue(PostEffectManager.installedDefinitions().containsKey(Identifier.parse("nekojs:setup_gray")));
    }

    private static void clearClientScripts() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.CLIENT);
        Files.createDirectories(dir);
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void resetDeclarations() {
        Set<Identifier> installed = new LinkedHashSet<>(PostEffectManager.installedDefinitions().keySet());
        PostEffectManager.installGeneration(-1L, Map.of(), installed);
    }

    private static ScriptPropertyRegistry newPropertyRegistry() {
        var impl = new ScriptPropertyRegistry.Impl();
        impl.register(ScriptProperty.AFTER);
        impl.register(ScriptProperty.MODLOADED);
        impl.register(ScriptProperty.DISABLE);
        impl.register(ScriptProperty.PRIORITY);
        impl.freeze();
        return impl;
    }

    private static final class StubPluginRuntime implements IPluginRuntime {
        private final Map<String, EventGroup> groups;

        StubPluginRuntime(Map<String, EventGroup> groups) {
            this.groups = groups;
        }

        @Override public Map<String, Binding> bindings(ScriptType type) { return Map.of(); }
        @Override public Map<String, EventGroup> eventGroups() { return groups; }

        @Override
        public List<com.tkisor.nekojs.api.event.ModuleEventGroup> moduleEventGroups() {
            var registry = new com.tkisor.nekojs.api.event.EventGroupRegistry.Impl().scopedTo("nekojs");
            groups.values().forEach(registry::register);
            return registry.moduleGroups();
        }

        @Override public List<com.tkisor.nekojs.api.JSTypeAdapter<?>> adapters() { return List.of(); }
        @Override public List<com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry> typeDocs() { return List.of(); }
        @Override public List<com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry> manualDeclarations() { return List.of(); }
        @Override public Map<String, String> nodeModules() { return Map.of(); }
        @Override public Map<String, com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry> recipeNamespaces() { return Map.of(); }
        @Override public void beforeRecipeLoading(com.tkisor.nekojs.api.recipe.RecipeLifecycleContext context) {}
        @Override public void afterRecipes(com.tkisor.nekojs.api.recipe.RecipeLifecycleContext context) {}
        @Override public void fireInit() {}
        @Override public void fireInitStartup() {}
        @Override public void fireAfterInit() {}
        @Override public void fireBeforeScriptsLoaded(ScriptType type) {}
        @Override public void fireAfterScriptsLoaded(ScriptType type) {}
        @Override public com.tkisor.nekojs.api.surface.ApiRuntimeView apiRuntime(com.tkisor.nekojs.api.surface.EnvironmentKey environment) { return null; }
        @Override public Object managedApiImplementation(com.tkisor.nekojs.api.surface.ApiSymbolId globalId) { return null; }
    }
}
//?}
