package com.tkisor.nekojs.network;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.bindings.event.NetworkEvents;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.script.ScriptEnvironmentFactory;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Engine;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.state.GlobalStateStores;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.platform.PlatformCapability;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Starts at the main-thread entry to {@link NetworkMessageHandler}, after the loader's
/// thread switch. A {@link NekoScriptPayload} reaches only the matching {@link NetworkEvents}
/// listeners in the active {@link ScriptManager} generation.
class NetworkGenerationRoutingTest {

    // ---- Test bindings ----

    /// Tags distinguish callbacks from different generations.
    public static final class Recorder {
        private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();

        public void hit(Object tag) {
            hits.computeIfAbsent(String.valueOf(tag), ignored -> new AtomicInteger()).incrementAndGet();
        }

        public void cancelContext() throws ReflectiveOperationException {
            var borrowed = Context.getCurrent();
            var field = ScriptManager.class.getDeclaredField("CONTEXT_TO_MANAGER");
            field.setAccessible(true);
            // Only the registered creator wrapper owns the right to cancel its Context.
            for (Object key : ((Map<?, ?>) field.get(null)).keySet()) {
                if (key instanceof Context owner && owner.equals(borrowed)) {
                    owner.close(true);
                    return;
                }
            }
            throw new AssertionError("Current Context has no registered creator wrapper");
        }

        public int hitsOf(String tag) {
            AtomicInteger value = hits.get(tag);
            return value == null ? 0 : value.get();
        }
    }

    /**
     * Java-side trigger injected into scripts: it simulates a script-channel packet arriving on the
     * platform main thread in the middle of a script run.
     */
    public static final class PacketTrigger implements AutoCloseable {
        private volatile Runnable action = () -> {};

        public void now() {
            action.run();
        }

        void bind(Runnable action) {
            this.action = action;
        }

        @Override
        public void close() {
            bind(() -> {});
        }
    }

    /**
     * Bridge that records lifecycle cleanup of the real {@link NetworkEvents} source group.
     */
    static final class NetworkEventBridge implements ScriptEventBridge {
        final List<ScriptType> clearListenerCalls = new CopyOnWriteArrayList<>();

        @Override
        public void bindEvents(Value bindings, ScriptType type) {
            // Native event groups are available only through their explicit module.
        }

        @Override
        public void clearListeners(ScriptType type) {
            clearListenerCalls.add(type);
            NetworkEvents.GROUP.clearListeners(type);
        }
    }

    static final class StubPluginRuntime implements IPluginRuntime {
        private final Recorder recorder;
        private final PacketTrigger trigger;

        StubPluginRuntime(Recorder recorder, PacketTrigger trigger) {
            this.recorder = recorder;
            this.trigger = trigger;
        }

        @Override
        public Map<String, Binding> bindings(ScriptType type) {
            return Map.of(
                    "Recorder", Binding.of("Recorder", recorder),
                    "Trigger", Binding.of("Trigger", trigger));
        }

        @Override
        public Map<String, EventGroup> eventGroups() {
            // Module subscriptions and lifecycle cleanup share the same source group.
            return Map.of("nekojs:NetworkEvents", NetworkEvents.GROUP);
        }

        @Override
        public List<ModuleEventGroup> moduleEventGroups() {
            var registry = new EventGroupRegistry.Impl().scopedTo("nekojs");
            registry.register(NetworkEvents.GROUP);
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

    // ---- Wiring ----

    @BeforeAll
    static void initPlatform() {
        // Reuse any platform already initialized in this JVM.
        try {
            Field instance = Platform.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                // Isolate script cleanup from other test JVMs.
                String dirId = "nekojs-nettest-" + Integer.toHexString(
                        Path.of("").toAbsolutePath().toRealPath().hashCode());
                Path gameDir = TestGameDirs.unique(dirId);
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
            throw new RuntimeException("Failed to initialize Platform for tests", e);
        }
    }

    @BeforeEach
    void cleanScriptDir() throws Exception {
        NetworkEvents.GROUP.clearListeners(ScriptType.SERVER);
        NetworkEvents.GROUP.clearListeners(ScriptType.CLIENT);
        for (ScriptType type : List.of(ScriptType.SERVER, ScriptType.CLIENT)) {
            Path dir = ScriptTypeEnv.scriptsDir(type);
            Files.createDirectories(dir);
            try (var stream = Files.list(dir)) {
                for (Path path : stream.toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    @AfterEach
    void sweepBuses() {
        NetworkEvents.GROUP.clearListeners(ScriptType.SERVER);
        NetworkEvents.GROUP.clearListeners(ScriptType.CLIENT);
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

    private static SandboxConfig defaultSandboxConfig() {
        // Ordinary lifecycle fixtures use no production resource-control policy.
        return new SandboxConfig(false, false, false, false, true, true, false, true);
    }

    private static final class ManagerHarness implements AutoCloseable {
        final Engine engine = Engine.newBuilder().build();
        final NetworkEventBridge bridge = new NetworkEventBridge();
        final Recorder recorder = new Recorder();
        final PacketTrigger trigger = new PacketTrigger();
        final ScriptManager manager;
        final ScriptType scriptType;

        ManagerHarness(SandboxConfig config) {
            this(config, ScriptType.SERVER);
        }

        ManagerHarness(SandboxConfig config, ScriptType scriptType) {
            NekoJSPaths paths = NekoJSPaths.get();
            this.scriptType = scriptType;
            StubPluginRuntime pluginRuntime = new StubPluginRuntime(recorder, trigger);
            DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
            NekoCoreContext core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
            ScriptCompilerRegistry compilers = ScriptCompilersPoint.bundled();
            NekoModulePipelineCache cache =
                    NekoModuleTestFixtures.newCache(paths,
                            compilers, config);
            NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(core, paths,
                    pluginRuntime, cache);
            ScriptEnvironmentFactory environmentFactory =
                    new ScriptEnvironmentFactory(bridge, pluginRuntime, sandboxFactory,
                            new GlobalStateStores());
            this.manager = new ScriptManager(scriptType, bridge, pluginRuntime,
                    newPropertyRegistry(), tracker, paths, config, environmentFactory, List.of(), cache);
            this.trigger.bind(() -> NetworkMessageHandler.postServerEvent(
                    new NekoScriptPayload("ch", new CompoundTag()), null));
        }

        void writeScript(String fileName, String source) throws Exception {
            Files.writeString(ScriptTypeEnv.scriptsDir(scriptType).resolve(fileName), source);
        }

        void loadAndRun() {
            manager.discoverScripts();
            manager.loadScripts();
        }

        void reload() {
            manager.reloadScripts();
        }

        void postServerPacket() {
            NetworkMessageHandler.postServerEvent(
                    new NekoScriptPayload("ch", new CompoundTag()), null);
        }

        void postClientPacket() {
            NetworkMessageHandler.postClientEvent(
                    new NekoScriptPayload("ch", new CompoundTag()));
        }

        @Override
        public void close() {
            manager.close();
            engine.close();
        }
    }

    private static Context currentContext(ScriptManager manager) throws Exception {
        Field field = ScriptManager.class.getDeclaredField("runtime");
        field.setAccessible(true);
        Object environment = field.get(manager);
        Method contextAccessor = environment.getClass().getDeclaredMethod("context");
        contextAccessor.setAccessible(true);
        return (Context) contextAccessor.invoke(environment);
    }

    // ---- fixture ----

    @Test
    void serverPacketRoutesToActiveListenerByChannel() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(defaultSandboxConfig())) {
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    Recorder.hit('v1-entry');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v1-l:' + event.channel); });
                    NetworkEvents.server('other', function (event) { Recorder.hit('v1-other'); });
                    """);
            harness.loadAndRun();
            assertEquals(1, harness.recorder.hitsOf("v1-entry"));

            harness.postServerPacket();
            assertEquals(1, harness.recorder.hitsOf("v1-l:ch"), "packet must hit the matching-channel listener");
            assertEquals(0, harness.recorder.hitsOf("v1-other"), "other-channel listener must not fire");

            // A valid channel with no listener should drop the packet without throwing.
            assertDoesNotThrow(() -> NetworkMessageHandler.postServerEvent(
                    new NekoScriptPayload("unknown_channel", new CompoundTag()), null));
            assertEquals(0, harness.recorder.hitsOf("v1-other"));
        }
    }

    @Test
    void clientPacketRoutesOnlyToClientBus() throws Exception {
        try (ManagerHarness serverHarness = new ManagerHarness(defaultSandboxConfig())) {
            serverHarness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('server-l'); });
                    """);
            serverHarness.loadAndRun();

            try (ManagerHarness clientHarness = new ManagerHarness(defaultSandboxConfig(), ScriptType.CLIENT)) {
                clientHarness.writeScript("entry.js", """
                        const { NetworkEvents } = require('nekojs:event/versioned');
                        NetworkEvents.client('ch', function (event) { Recorder.hit('client-l:' + event.channel); });
                        """);
                clientHarness.loadAndRun();

                clientHarness.postClientPacket();
                assertEquals(1, clientHarness.recorder.hitsOf("client-l:ch"),
                        "S2C packet must hit the CLIENT listener via the CLIENT bus");
                assertEquals(0, serverHarness.recorder.hitsOf("server-l"),
                        "S2C packet must not leak into the SERVER bus");
            }
        }
    }

    /// Until commit, only the active generation receives packets. Commit switches delivery
    /// to the new listeners without duplicates.
    @Test
    void candidatePhasePacketIsServedByActiveAndNeverEntersCandidate() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(defaultSandboxConfig())) {
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v1-l'); });
                    """);
            harness.loadAndRun();
            harness.postServerPacket();
            assertEquals(1, harness.recorder.hitsOf("v1-l"));

            // Trigger delivery after candidate registration but before commit.
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v2-l'); });
                    Recorder.hit('v2-entry');
                    Trigger.now();
                    """);
            harness.reload();

            assertEquals(1, harness.recorder.hitsOf("v2-entry"), "reload must run the candidate entry once");
            assertEquals(2, harness.recorder.hitsOf("v1-l"),
                    "packet arriving before commit must be served by the active generation");
            assertEquals(0, harness.recorder.hitsOf("v2-l"),
                    "candidate listener must not receive packets before commit");

            harness.postServerPacket();
            assertEquals(1, harness.recorder.hitsOf("v2-l"), "post-commit packet handled exactly once by new generation");
            assertEquals(2, harness.recorder.hitsOf("v1-l"), "old generation listener never fires again");

            harness.postServerPacket();
            assertEquals(2, harness.recorder.hitsOf("v2-l"), "steady state: new generation keeps receiving");
            assertEquals(2, harness.recorder.hitsOf("v1-l"));

            assertTrue(harness.bridge.clearListenerCalls.contains(ScriptType.SERVER),
                    "commit must sweep old-generation network listeners via the bridge");
        }
    }

    @Test
    void consecutiveReloadsKeepOnlyLatestGenerationReceiving() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(defaultSandboxConfig())) {
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v1'); });
                    """);
            harness.loadAndRun();
            long base = harness.manager.generationId();

            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v2'); });
                    """);
            harness.reload();
            long afterFirst = harness.manager.generationId();

            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v3'); });
                    """);
            harness.reload();
            long afterSecond = harness.manager.generationId();

            assertTrue(afterFirst > base && afterSecond > afterFirst, "generation must advance monotonically");

            harness.postServerPacket();
            assertEquals(1, harness.recorder.hitsOf("v3"));
            assertEquals(0, harness.recorder.hitsOf("v1"));
            assertEquals(0, harness.recorder.hitsOf("v2"));
        }
    }

    /// A queued packet delivered after close must be dropped without re-entering the closed context.
    @Test
    void closeDropsInFlightPacketsAndNeverTouchesClosedContext() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(defaultSandboxConfig())) {
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v1-l'); });
                    """);
            harness.loadAndRun();
            harness.postServerPacket();
            assertEquals(1, harness.recorder.hitsOf("v1-l"));

            Context closedContext = currentContext(harness.manager);
            harness.manager.close();

            assertDoesNotThrow(harness::postServerPacket);
            assertEquals(1, harness.recorder.hitsOf("v1-l"), "in-flight packet after close must be dropped");

            assertThrows(Exception.class, () -> closedContext.eval("js", "1 + 1"));
            assertThrows(IllegalStateException.class, () -> ScriptManager.from(closedContext));
            assertFalse(harness.manager.isActiveFailed(), "clean close is not an isolated failure");
        }
    }

    /** Explicit cancellation isolates the active generation and drops packets until an explicit reload. */
    @Test
    void isolatedActiveFailureDropsInFlightPackets() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(defaultSandboxConfig())) {
            // Register first, then cancel explicitly; the listener remains installed until reload/close.
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v1-l'); });
                    Recorder.cancelContext();
                    """);
            harness.loadAndRun();

            assertTrue(harness.manager.isActiveFailed(),
                    "explicit cancellation of the active context must enter isolated failure");

            assertDoesNotThrow(harness::postServerPacket);
            assertEquals(0, harness.recorder.hitsOf("v1-l"),
                    "in-flight packet must be dropped for the killed context, without dispatching into it");

            // A dropped packet must not trigger recovery.
            long generationAtFailure = harness.manager.generationId();
            harness.postServerPacket();
            assertEquals(generationAtFailure, harness.manager.generationId());

            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v2-l'); });
                    """);
            harness.reload();
            assertFalse(harness.manager.isActiveFailed(), "explicit reload clears the isolated failure");
            harness.postServerPacket();
            assertEquals(1, harness.recorder.hitsOf("v2-l"));
            assertEquals(0, harness.recorder.hitsOf("v1-l"));
        }
    }

    /// A listener failure must not escape to the main thread or prevent later callbacks.
    @Test
    void listenerExceptionIsContainedAndDoesNotAbortDispatch() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(defaultSandboxConfig())) {
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { throw new Error('listener boom'); });
                    NetworkEvents.server('ch', function (event) { Recorder.hit('healthy-l'); });
                    """);
            harness.loadAndRun();

            assertDoesNotThrow(harness::postServerPacket,
                    "listener exceptions must not propagate out of the neutral post core");
            assertEquals(1, harness.recorder.hitsOf("healthy-l"),
                    "a failing listener must not abort dispatch of the remaining listeners");
        }
    }

    @Test
    void repeatedCloseAndLatePacketsAreSafe() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(defaultSandboxConfig())) {
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('ch', function (event) { Recorder.hit('v1-l'); });
                    """);
            harness.loadAndRun();
            harness.manager.close();
            assertDoesNotThrow(harness.manager::close, "close is idempotent");
            assertDoesNotThrow(harness::postServerPacket);
            assertEquals(0, harness.recorder.hitsOf("v1-l"));

            assertDoesNotThrow(harness::postServerPacket, "late packets stay safe after repeated close");
            assertEquals(0, harness.recorder.hitsOf("v1-l"), "no listener may fire after close");
        }
    }
}
