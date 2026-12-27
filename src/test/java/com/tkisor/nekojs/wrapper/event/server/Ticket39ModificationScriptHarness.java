package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.ResourceTracker;
import com.tkisor.nekojs.core.state.GlobalStateStores;
import com.tkisor.nekojs.script.ScriptContainer;
import com.tkisor.nekojs.script.ScriptEnvironmentFactory;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import graal.graalvm.polyglot.Engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.data.ScriptId;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.core.DefaultScriptEventBridge;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.platform.PlatformCapability;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import java.lang.reflect.Field;
import java.util.Set;

/// Runs modification scripts with vanilla registries and an isolated server manager.
/// Tests observe native item and block changes applied by [ModificationDomainOwner]
/// through reload results, component reads and diagnostics.
final class Ticket39ModificationScriptHarness implements AutoCloseable {

    private final ResourceTracker resources = new ResourceTracker();
    final GlobalStateStores globals = new GlobalStateStores();
    final Path entry;
    final ModificationDomainOwner owner;
    final ScriptManager manager;

    Ticket39ModificationScriptHarness(Path gameDir, Map<String, EventGroup> extraGroups) throws IOException {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        entry = Files.createDirectories(paths.serverScripts().resolve("src")).resolve("example.js");
        Files.createFile(entry);
        try {
            var groups = new LinkedHashMap<String, EventGroup>();
            groups.put("ItemEvents", ItemEvents.GROUP);
            groups.putAll(extraGroups);
            var pluginRuntime = new StubPluginRuntime(groups);
            var bridge = new FixtureEventBridge();
            bridge.setPluginRuntime(pluginRuntime);
            var engine = resources.track("engine", Engine.newBuilder().build());
            owner = resources.track("modification baselines", new ModificationDomainOwner());
            resources.cleanup("generation stores", globals::closeAll);
            var config = new SandboxConfig(false, false, false, false, true, true, false, true);
            var tracker = new DefaultErrorTracker(paths, config);
            var core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
            var compilers = ScriptCompilerRegistry.createRuntimeRegistry();
            var cache = resources.track("module cache", NekoModuleTestFixtures.newCache(paths, compilers, config));
            var sandbox = new NekoSandboxFactory(core, paths, compilers, pluginRuntime, cache);
            var environments = new ScriptEnvironmentFactory(bridge, pluginRuntime, sandbox, globals);
            var properties = newPropertyRegistry();

            // The runtime root always builds its executor against the active game and scans its packs.
            // Keep the executor, sandbox and discovery on one JUnit-owned workspace instead.
            manager = resources.track("server scripts", new ScriptManager(ScriptType.SERVER, bridge,
                    pluginRuntime, properties, tracker, paths, config, environments, List.of(owner), cache));
            var id = ScriptId.of("nekojs", ScriptType.SERVER.name + "/src/example.js");
            manager.configurePackPartition(null, () ->
                    Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS) && cache.filePolicy().isSupportedScriptFile(entry)
                            ? List.of(new ScriptContainer(id, ScriptType.SERVER, entry, properties)) : List.of());
        } catch (RuntimeException | Error failure) {
            try { resources.close(); } catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /** Platform stub and gameDir. The test tree uses {@code TestGameDirs.unique}, isolated by PID. */
    static void ensurePlatformInitialized() {
        try {
            Field instance = Platform.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                Path gameDir = TestGameDirs.unique("nekojs-ticket39-e2e");
                gameDir.toFile().mkdirs();
                Platform.init(new IPlatform() {
                    @Override public boolean isClient() { return false; }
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
            throw new IllegalStateException("Failed to initialize Platform for ticket 39 script E2E tests", e);
        }
    }

    void writeServerScript(String source) throws IOException {
        Files.writeString(entry, source, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                LinkOption.NOFOLLOW_LINKS);
    }

    /** Collection point of the initial generation; production triggers it on server about-to-start. */
    void applyInitialPlan() {
        owner.applyInitialPlan(null);
    }

    @Override
    public void close() {
        resources.close();
    }

    /// The event groups are shared with the game. Replace only this fixture's listeners.
    private final class FixtureEventBridge extends DefaultScriptEventBridge {
        FixtureEventBridge() { super(null); }

        @Override
        public ListenerBatch prepareCandidateListeners(ScriptType type, List<EventBusJS.PendingListener> pending) {
            var previous = manager.activeContextForPackOwner();
            return preparePackListeners(type, pending, previous == null ? Set.of() : Set.of(previous));
        }

        @Override
        public void clearListeners(ScriptType type) {
            prepareCandidateListeners(type, List.of()).finish();
        }
    }

    /** Plugin runtime stub: it exposes the event groups and nothing to bind. */
    private static final class StubPluginRuntime implements IPluginRuntime {
        private final Map<String, EventGroup> groups;

        StubPluginRuntime(Map<String, EventGroup> groups) {
            this.groups = groups;
        }

        @Override
        public Map<String, Binding> bindings(ScriptType type) {
            return Map.of();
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
