//? if neoforge {
package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingExposure;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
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
import net.neoforged.bus.api.ICancellableEvent;

/**
 * Reload harness for script paths (version-tree test tree, NeoForge side): a real root, the real
 * Graal pipeline and the real gameplay event groups (static singletons). Scripts register
 * listeners through {@code PlayerEvents/LevelEvents/CommandEvents/...}, and SERVER load/reload
 * goes through the production lifecycle entries ({@code loadScripts} / {@code root.reload}).
 *
 * <p>Uses the same assembly sequence and the same Platform/gameDir stub as the other script-path
 * harnesses; this harness's families are the gameplay event groups, and its constructor installs the
 * cancellability predicate on the <b>very first line</b>, following the production
 * {@code NekoJSMod} constructor order, so cancellable family buses are not frozen wrong. It needs
 * no vanilla registry: scripts only attach key-less listeners (keyed registration needs real
 * {@code Item}/{@code EntityType} values), so its cases truly run, and only run, on a headless
 * JVM.
 */
final class Ticket24GameplayEventReloadHarness implements AutoCloseable {

    private final Map<String, EventGroup> groups = new LinkedHashMap<>();
    private final StubPluginRuntime pluginRuntime = new StubPluginRuntime(groups);
    /** The production bridge (batch swap on prepare/finish), not the interface's legacy fallback. */
    private final DefaultScriptEventBridge bridge =
            new DefaultScriptEventBridge(null);

    final Engine engine = Engine.newBuilder().build();
    final NekoRuntimeRoot root;

    Ticket24GameplayEventReloadHarness() {
        // production init order: predicate first, family class-init afterwards
        EventBusJS.setExternalCancellabilityPredicate(
                ICancellableEvent.class::isAssignableFrom);
        groups.put("BlockEvents", BlockEvents.GROUP);
        groups.put("ItemEvents", ItemEvents.GROUP);
        groups.put("LevelEvents", LevelEvents.GROUP);
        groups.put("PlayerEvents", PlayerEvents.GROUP);
        groups.put("CommandEvents", CommandEvents.GROUP);
        groups.put("CapabilityEvents", CapabilityEvents.GROUP);
        groups.put("GoalEvents", GoalEvents.GROUP);
        groups.put("EntityEvents", EntityEvents.GROUP);
        bridge.setPluginRuntime(pluginRuntime);
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, false, true);
        DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
        NekoCoreContext core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
        ScriptCompilerRegistry compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        NekoModulePipelineCache cache =
                NekoModuleTestFixtures.newCache(paths, compilers, config);
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(core, paths, compilers, pluginRuntime, cache);
        root = new NekoRuntimeRoot(core, pluginRuntime, bridge, newPropertyRegistry(), sandboxFactory, cache);
        root.createScriptManager(ScriptType.STARTUP).discoverScripts();
        root.createScriptManager(ScriptType.SERVER).discoverScripts();
    }

    /** Platform stub and gameDir (test-tree convention: {@code TestGameDirs.unique} isolates by PID). */
    static void ensurePlatformInitialized() {
        try {
            Field instance = Platform.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                Path gameDir = TestGameDirs.unique("nekojs-ticket24-reload");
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
            throw new IllegalStateException("Failed to initialize Platform for ticket 24 gameplay reload tests", e);
        }
    }

    /** Writes one script (same name overwrites). */
    void writeScript(ScriptType type, String name, String source) throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(type);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name), source);
    }

    /** Non-transactional initial load (production triggers it at server about-to-start / startup construction). */
    void loadScripts(ScriptType type) {
        var manager = root.scriptManagerOf(type);
        manager.discoverScripts();
        manager.loadScripts();
    }

    /** Transactional reload (production triggers it via /nekojs reload server). */
    void reloadScripts(ScriptType type) {
        root.reload(type);
    }

    /** Empties the script directory of the given type (each case stays isolated, no cross-case leftovers). */
    static void clearScripts(ScriptType type) throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(type);
        Files.createDirectories(dir);
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @Override
    public void close() {
        try {
            groups.values().forEach(group -> {
                group.clearListeners(ScriptType.SERVER);
                group.clearListeners(ScriptType.STARTUP);
            });
            root.closeSilently();
        } finally {
            engine.close();
        }
    }

    /** Plugin runtime stub: advertises only event groups and an empty binding surface. */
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
            return registry.moduleGroups().stream().map(StubPluginRuntime::allowHeadlessEntityProbes).toList();
        }

        private static ModuleEventGroup allowHeadlessEntityProbes(ModuleEventGroup module) {
            if (module.group() != EntityEvents.GROUP || module.category() != BindingExposure.Category.VERSION) {
                return module;
            }
            // The reload test posts lists into the real buses. The native side predicates need a
            // level and entity only available in the game JVM. Keep them for all native payloads.
            var filters = new LinkedHashMap<>(module.deliveryFilters());
            for (String name : List.of("joinLevel", "leaveLevel")) {
                filters.computeIfPresent(name, (ignored, filter) ->
                        event -> event instanceof List<?> || filter.test(event));
            }
            return new ModuleEventGroup(module.owner(), module.category(), module.group(), module.events(),
                    module.views(), module.selectors(), module.scriptTypes(), module.eventScriptTypes(),
                    filters, module.notificationOnlyEvents());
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
