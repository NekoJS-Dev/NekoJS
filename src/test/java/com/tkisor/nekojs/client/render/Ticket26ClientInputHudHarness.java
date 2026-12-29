//? if >=26 {
package com.tkisor.nekojs.client.render;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.bindings.event.client.KeyBindEvents;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import graal.graalvm.polyglot.Engine;
import graal.graalvm.polyglot.Context;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.core.DefaultScriptEventBridge;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.platform.PlatformCapability;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import java.lang.reflect.Field;
import java.util.Set;

/// Compares HUD callbacks before and after a client script reload to distinguish
/// pending, committed and rejected renderer changes.
public final class Ticket26ClientInputHudHarness implements AutoCloseable {

    /** Extra event groups. ClientEvents carries hudRender/hud; KeyBindEvents carries
     * register/pressed/released/tick. */
    private final Map<String, EventGroup> groups = new LinkedHashMap<>();
    private final DefaultScriptEventBridge bridge =
            new DefaultScriptEventBridge(null);
    private final StubPluginRuntime pluginRuntime = new StubPluginRuntime(groups);

    public final Engine engine = Engine.newBuilder().build();
    public final NekoRuntimeRoot root;

    public Ticket26ClientInputHudHarness() {
//? if neoforge {
        groups.put("ClientEvents", com.tkisor.nekojs.bindings.event.client.ClientEvents.GROUP);
//?} else {
        /*groups.put("ClientEvents", com.tkisor.nekojs.fabric.event.FabricClientEventBindings.CLIENT_EVENTS);
*///?}
        groups.put("KeyBindEvents", KeyBindEvents.GROUP);
        bridge.setPluginRuntime(pluginRuntime);
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, false, true);
        DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
        NekoCoreContext core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.bundled();
        NekoModulePipelineCache cache =
                NekoModuleTestFixtures.newCache(paths, compilers, config);
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(core, paths, pluginRuntime, cache);
        root = new NekoRuntimeRoot(core, pluginRuntime, bridge, newPropertyRegistry(), sandboxFactory, cache);
        // Same wiring as the client dist branch of NekoJSMod.registerClient: the collector of the
        // renderer registration domain must be registered so even an empty batch reaches the commit
        // point and swaps in the production tables.
        root.registerDomainCollector(new ClientRenderDomainOwner());
        root.createScriptManager(ScriptType.CLIENT).discoverScripts();
    }

    /** Platform stub and gameDir. Test-tree convention: {@code TestGameDirs.unique} isolates by PID. */
    public static void ensurePlatformInitialized() {
        try {
            Field instance = Platform.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                Path gameDir = TestGameDirs.unique("nekojs-ticket26-input-hud");
                gameDir.toFile().mkdirs();
                Platform.init(new IPlatform() {
                    @Override public boolean isClient() { return true; }
                    @Override public boolean isDevelopment() { return true; }
                    @Override public String getMcVersion() { return "0.0.0"; }
                    @Override public Path getGameDir() { return gameDir; }
                    @Override public Map<String, IModInfo> getMods() { return Map.of(); }
                    @Override public IModInfo getInfo(String modID) { return null; }
                    @Override public Set<PlatformCapability> capabilities() { return Set.of(); }
                    @Override public String getLoaderId() { return "test"; }
                    @Override public String getLoaderVersion() { return "0"; }
                });
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize Platform for ticket 26 client input/HUD tests", e);
        }
    }

    /** Writes a CLIENT script, overwriting a file with the same name. */
    public void writeClientScript(String name, String source) throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.CLIENT);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name), source);
    }

    /** Non-transactional initial load, triggered in production from client setup
     * ({@code NekoJSClient.onClientSetup}). */
    public void loadClientScripts() throws Exception {
        var manager = root.scriptManagerOf(ScriptType.CLIENT);
        manager.discoverScripts();
        manager.loadScripts();
    }

    /** Transactional CLIENT reload, triggered in production by an F3+T resource reload. */
    public void reloadClientScripts() {
        root.reload(ScriptType.CLIENT);
    }

    /** Empties the CLIENT script directory so leftover files from one test cannot reach the next. */
    public static void clearClientScripts() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.CLIENT);
        Files.createDirectories(dir);
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /// Resets renderers and generation state between tests.
    public static void resetRegistry() {
        ClientRenderRegistry.clearAll();
    }

    /// Returns the renderer IDs recorded for one frame of this HUD layer, in call order.
    public static List<String> dispatchHud(String layer) {
        List<String> calls = new ArrayList<>();
        ClientRenderRegistry.dispatchHud(hudLayer(layer), calls, "gui");
        return calls;
    }

    /** Whether the given HUD layer has a live renderer installed (the per-frame fast path the render hook checks). */
    public static boolean hasHud(String layer) {
        return ClientRenderRegistry.hasHud(hudLayer(layer));
    }

    private static ClientRenderRegistry.HudLayer hudLayer(String layer) {
        return switch (layer) {
            case "background" -> ClientRenderRegistry.HudLayer.BACKGROUND;
            case "normal" -> ClientRenderRegistry.HudLayer.NORMAL;
            case "foreground" -> ClientRenderRegistry.HudLayer.FOREGROUND;
            default -> throw new IllegalArgumentException("unknown hud layer " + layer);
        };
    }

    @Override
    public void close() {
        try {
            groups.values().forEach(group -> group.clearListeners(ScriptType.CLIENT));
            root.closeSilently();
        } finally {
            engine.close();
        }
    }


    /** Cancels the owning creator Context, never the restricted view returned to guest callbacks. */
    public static final class Recorder {
        public void cancelContext() throws ReflectiveOperationException {
            Context borrowed = Context.getCurrent();
            Field field = ScriptManager.class.getDeclaredField("CONTEXT_TO_MANAGER");
            field.setAccessible(true);
            if (field.get(null) instanceof Map<?, ?> owners) {
                for (Object key : owners.keySet()) {
                    if (key instanceof Context owned && owned.equals(borrowed)) {
                        owned.close(true);
                        return;
                    }
                }
            }
            throw new AssertionError("The evaluating candidate must have a creator-owned Context");
        }
    }

    /** Exposes event groups and the test-owned explicit cancellation helper. */
    private static final class StubPluginRuntime implements IPluginRuntime {
        private final Map<String, EventGroup> groups;
        private final Recorder recorder = new Recorder();

        StubPluginRuntime(Map<String, EventGroup> groups) {
            this.groups = groups;
        }

        @Override
        public Map<String, Binding> bindings(ScriptType type) {
            return Map.of("Recorder", Binding.of("Recorder", recorder));
        }

        @Override
        public Map<String, EventGroup> eventGroups() {
            return groups;
        }

        @Override
        public List<ModuleEventGroup> moduleEventGroups() {
            var registry = new EventGroupRegistry.Impl().scopedTo("nekojs");
            groups.values().forEach(registry::register);
            return registry.moduleGroups();
        }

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

    private static ScriptPropertyRegistry newPropertyRegistry() {
        var impl = new ScriptPropertyRegistry.Impl();
        impl.register(ScriptProperty.AFTER);
        impl.register(ScriptProperty.MODLOADED);
        impl.register(ScriptProperty.DISABLE);
        impl.register(ScriptProperty.PRIORITY);
        impl.freeze();
        return impl;
    }
}
//?}
