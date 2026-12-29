package com.tkisor.nekojs.wrapper;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.inject.EntityExtension;
import com.tkisor.nekojs.api.inject.EntityPDataStore;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.bindings.event.NetworkEvents;
import com.tkisor.nekojs.bindings.static_access.ClientDataJS;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.network.NekoScriptPayload;
import com.tkisor.nekojs.network.NetworkMessageHandler;
import com.tkisor.nekojs.script.ScriptEnvironmentFactory;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataStore;
import com.tkisor.nekojs.wrapper.pdata.PDataSyncService;
import com.tkisor.nekojs.wrapper.pdata.PersistentDataJS;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Engine;
import graal.graalvm.polyglot.Value;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import com.google.gson.JsonParser;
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
import com.tkisor.nekojs.network.PDataSyncPacket;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.platform.PlatformCapability;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The client PData mirror and ClientData store live outside the script runtime.
/// They survive reloads, failed candidates, and root closure. Platform hooks
/// clear them on disconnect or when leaving a world.
///
/// Server-side entity data belongs to the entity, so replacing its script
/// environment must not undo writes made by the previous generation.
class DataSyncGenerationBoundaryTest {

    // ---- Test binding objects ----

    public static final class Recorder {
        private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
        private final CountDownLatch cancellationReady = new CountDownLatch(1);
        private volatile Context cancellationContext;

        public void readyForCancellation() {
            cancellationContext = Context.getCurrent();
            cancellationReady.countDown();
        }

        public void hit(Object tag) {
            hits.computeIfAbsent(String.valueOf(tag), ignored -> new AtomicInteger()).incrementAndGet();
        }

        public int hitsOf(String tag) {
            AtomicInteger value = hits.get(String.valueOf(tag));
            return value == null ? 0 : value.get();
        }

        public void record(String tag, Object value) {
            hits.put(String.valueOf(tag), new AtomicInteger(value instanceof Number n ? n.intValue() : -1));
        }

        public int valueOf(String tag) {
            AtomicInteger value = hits.get(String.valueOf(tag));
            return value == null ? 0 : value.get();
        }
    }

    /** Entity pdata facade: exposes the in-memory container (by id) for scripts to read and write.
     * The production equivalent is EntityExtension#neko$pdata. */
    public static final class PDataFacade {
        private final int entityId;

        PDataFacade(int entityId) {
            this.entityId = entityId;
        }

        public CompoundTag tag() {
            return EntityPDataStore.get().get(entityId, EntityExtension.NEKO_PDATA_KEY);
        }

        /** Version-independent int read (26.x getIntOr, 1.21.1 getInt). */
        public int read(String key) {
//? if >=26 {
            return tag().getIntOr(key, -1);
//?} else {
            /*return tag().getInt(key);
*///?}
        }

        public void put(String key, int value) {
            CompoundTag tag = tag();
            tag.putInt(key, value);
            EntityPDataStore.get().set(entityId, EntityExtension.NEKO_PDATA_KEY, tag);
        }
    }

    static final class DataSyncEventBridge implements ScriptEventBridge {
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
        private final PDataFacade pdata;

        StubPluginRuntime(Recorder recorder, PDataFacade pdata) {
            this.recorder = recorder;
            this.pdata = pdata;
        }

        @Override
        public Map<String, Binding> bindings(ScriptType type) {
            return Map.of(
                    "Recorder", Binding.of("Recorder", recorder),
                    "Pdata", Binding.of("Pdata", pdata),
                    "clientData", Binding.of("clientData", new ClientDataJS()));
        }

        @Override
        public Map<String, EventGroup> eventGroups() {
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

    // ---- Assembly (same shape as the NetworkGenerationRoutingTest harness) ----

    @BeforeAll
    static void initPlatform() {
        try {
            Field instance = Platform.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                String dirId = "nekojs-datasynctest-" + Integer.toHexString(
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
    void cleanState() throws Exception {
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
        ClientDataStore.SHARED.clear();
        PDataSyncService.clearClientMirrors();
        EntityPDataStore.install(memoryAccess());
    }

    @AfterEach
    void sweepState() {
        NetworkEvents.GROUP.clearListeners(ScriptType.SERVER);
        NetworkEvents.GROUP.clearListeners(ScriptType.CLIENT);
        ClientDataStore.SHARED.clear();
        PDataSyncService.clearClientMirrors();
        EntityPDataStore.install(memoryAccess());
    }

    /// In-memory persistent data keyed by entity ID.
    private static EntityPDataStore.Access memoryAccess() {
        Map<Integer, CompoundTag> containers = new HashMap<>();
        return new EntityPDataStore.Access() {
            private CompoundTag container(int entityId) {
                return containers.computeIfAbsent(entityId, ignored -> new CompoundTag());
            }

            @Override
            public CompoundTag get(int entityId, String key) {
//? if >=26 {
                return container(entityId).getCompound(key).orElseGet(CompoundTag::new).copy();
//?} else {
                /*return container(entityId).getCompound(key).copy();
*///?}
            }

            @Override
            public void set(int entityId, String key, CompoundTag tag) {
                CompoundTag container = container(entityId);
                if (tag.isEmpty()) {
                    container.remove(key);
                } else {
                    container.put(key, tag.copy());
                }
            }
        };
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

    private static final class ManagerHarness implements AutoCloseable {
        final Engine engine = Engine.newBuilder().build();
        final DataSyncEventBridge bridge = new DataSyncEventBridge();
        final Recorder recorder = new Recorder();
        final PDataFacade pdata = new PDataFacade(42);
        final ScriptManager manager;
        final ScriptType scriptType;

        ManagerHarness(ScriptType scriptType) {
            SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, false, true);
            NekoJSPaths paths = NekoJSPaths.get();
            this.scriptType = scriptType;
            StubPluginRuntime pluginRuntime = new StubPluginRuntime(recorder, pdata);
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

        void reloadWithCancelledCandidate() {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread canceller = new Thread(() -> {
                try {
                    assertTrue(recorder.cancellationReady.await(5, TimeUnit.SECONDS),
                            "Candidate must reach its cancellation checkpoint");
                    Field candidate = ScriptManager.class.getDeclaredField("candidateContext");
                    candidate.setAccessible(true);
                    Context owned = (Context) candidate.get(manager);
                    assertTrue(owned != null, "Candidate owner must retain its creator Context");
                    assertEquals(recorder.cancellationContext, owned, "Checkpoint must identify the owned candidate");
                    owned.close(true);
                } catch (Throwable cancellationError) {
                    failure.set(cancellationError);
                }
            }, "data-sync-candidate-canceller");
            canceller.setDaemon(true);
            canceller.start();
            try {
                reload();
            } finally {
                try {
                    canceller.join(5_000L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("Interrupted while joining the candidate canceller", interrupted);
                } finally {
                    if (canceller.isAlive()) canceller.interrupt();
                }
                assertFalse(canceller.isAlive(), "Test-owned cancellation must finish before fixture cleanup");
                assertNull(failure.get(), "External cancellation must not fail");
            }
        }

        void postServerProbe() {
            NetworkMessageHandler.postServerEvent(
                    new NekoScriptPayload("probe", new CompoundTag()), null);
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

    private static void pushClientData(String key, String json) {
        ClientDataStore.SHARED.accept(key, JsonParser.parseString(json));
    }

    // ---- fixture ----

    /// A server reload replaces script listeners but keeps their synchronized data available.
    @Test
    void serverReloadKeepsClientStoresAndScriptReadsStable() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.SERVER)) {
            pushClientData("tick:counter", "303");
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    Recorder.record('read', clientData.get('tick:counter'));
                    NetworkEvents.server('probe', function () { Recorder.hit('l1'); });
                    """);
            harness.loadAndRun();
            assertEquals(303, harness.recorder.valueOf("read"), "v1 script must read the synced value");

            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    Recorder.record('read2', clientData.get('tick:counter'));
                    NetworkEvents.server('probe', function () { Recorder.hit('l2'); });
                    """);
            harness.reload();
            assertEquals(303, harness.recorder.valueOf("read2"),
                    "v2 generation must read the same value after reload (store survives reload)");

            harness.postServerProbe();
            assertEquals(1, harness.recorder.hitsOf("l2"), "new generation serves events");
            assertEquals(0, harness.recorder.hitsOf("l1"), "old generation is swept");
        }
    }

    @Test
    void replacementKeepsOldReadsDetachedAcrossClientReloadUntilTheStoreIsCleared() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.CLIENT)) {
            var client = new ClientDataJS();
            pushClientData("hud:mana", "{\"v\":1,\"max\":20}");
            Object previous = client.get("hud:mana");
            harness.writeScript("entry.js", "Recorder.record('v1', clientData.get('hud:mana').v);");
            harness.loadAndRun();
            assertEquals(1, harness.recorder.valueOf("v1"));

            pushClientData("hud:mana", "{\"v\":2}");
            assertEquals(1, client.size());
            assertEquals(Map.of("v", 2L), client.get("hud:mana"));
            harness.writeScript("entry.js", "Recorder.record('v2', clientData.get('hud:mana').v);");
            harness.reload();
            assertEquals(2, harness.recorder.valueOf("v2"));
            assertEquals(Map.of("v", 1L, "max", 20L), previous);

            pushClientData("hud:mana", "null");
            assertNull(client.get("hud:mana"));
            assertTrue(client.has("hud:mana"));
            ClientDataStore.SHARED.clear();
            assertFalse(client.has("hud:mana"));
            assertTrue(client.keys().isEmpty());
        }
    }

    @Test
    void clientReloadKeepsClientStores() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.CLIENT)) {
            pushClientData("hud:mana", "77");
            harness.writeScript("entry.js", """
                    Recorder.record('v1', clientData.get('hud:mana'));
                    """);
            harness.loadAndRun();
            assertEquals(77, harness.recorder.valueOf("v1"));

            harness.writeScript("entry.js", """
                    Recorder.record('v2', clientData.get('hud:mana'));
                    """);
            harness.reload();
            assertEquals(77, harness.recorder.valueOf("v2"), "client data must survive CLIENT reload");
        }
    }

    /** External candidate cancellation must preserve stores, active generation identity, and live listeners. */
    @Test
    void failedCandidateKeepsStoresAndActiveReads() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.SERVER)) {
            pushClientData("tick:counter", "55");
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('probe', function () {
                        Recorder.record('active-read', clientData.get('tick:counter'));
                        Recorder.hit('active-l');
                    });
                    """);
            harness.loadAndRun();

            Context active = currentContext(harness.manager);
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('probe', function () { Recorder.hit('candidate-l'); });
                    Recorder.readyForCancellation();
                    const end = Date.now() + 2_000;
                    for (let spin = 0; spin < 1_000_000_000 && Date.now() < end; spin++) {}
                    """);
            assertThrows(RuntimeException.class, harness::reloadWithCancelledCandidate,
                    "Externally cancelled candidate must fail the reload");
            assertEquals(active, currentContext(harness.manager),
                    "Failed candidate must not replace the active generation");

            harness.postServerProbe();
            assertEquals(55, harness.recorder.valueOf("active-read"),
                    "active generation must still read the same value after a failed reload");
            assertEquals(1, harness.recorder.hitsOf("active-l"), "active listener survives the failed candidate");
            assertEquals(0, harness.recorder.hitsOf("candidate-l"), "candidate listener never activated");
        }
    }

    /// Late packets can update Java stores after manager shutdown without invoking closed script callbacks.
    @Test
    void closeKeepsReceiveFaceSafeAndNeverTouchesClosedContext() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.SERVER)) {
            harness.writeScript("entry.js", """
                    const { NetworkEvents } = require('nekojs:event/versioned');
                    NetworkEvents.server('probe', function () { Recorder.hit('l1'); });
                    """);
            harness.loadAndRun();

            Context closedContext = currentContext(harness.manager);
            harness.manager.close();

            CompoundTag mirrorTag = new CompoundTag();
            mirrorTag.putInt("mana", 9);
            assertDoesNotThrow(() -> PDataSyncService.acceptClientSync(
                    new PDataSyncPacket(7, 1, mirrorTag)));
            assertDoesNotThrow(() -> pushClientData("late:key", "1"));
            assertTrue(PDataSyncService.hasPendingClientData(7), "mirror write after close is safe");
            assertEquals(1L, ClientDataStore.SHARED.get("late:key"), "client data write after close is safe");

            // The same shutdown must prevent any further script callbacks.
            assertDoesNotThrow(harness::postServerProbe);
            assertEquals(0, harness.recorder.hitsOf("l1"), "no callback may fire after close");
            assertThrows(Exception.class, () -> closedContext.eval("js", "1 + 1"),
                    "closed context must never be touched again");
        }
    }

    @Test
    void serverReloadDoesNotRollBackEntityPData() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.SERVER)) {
            harness.writeScript("entry.js", """
                    Pdata.put('ticket18', 303);
                    Recorder.record('v1', Pdata.read('ticket18'));
                    """);
            harness.loadAndRun();
            assertEquals(303, harness.recorder.valueOf("v1"));

            harness.writeScript("entry.js", """
                    Recorder.record('v2', Pdata.read('ticket18'));
                    """);
            harness.reload();
            assertEquals(303, harness.recorder.valueOf("v2"),
                    "entity pdata written by v1 must survive the reload and read back identically");
        }
    }

    /// After reload, scripts see the synchronized value and the mirror still rejects stale revisions.
    @Test
    void receiveFaceFeedsMirrorsIndependentOfGenerations() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.CLIENT)) {
            harness.writeScript("entry.js", """
                    Recorder.record('before', clientData.get('hud:mana'));
                    """);
            harness.loadAndRun();
            assertEquals(-1, harness.recorder.valueOf("before"),
                    "nothing synced yet: clientData.get reads back as script null (recorded as -1)");

            CompoundTag mirrorTag = new CompoundTag();
            mirrorTag.putInt("mana", 12);
            PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 2, mirrorTag));
            pushClientData("hud:mana", "12");

            harness.writeScript("entry.js", """
                    Recorder.record('after', clientData.get('hud:mana'));
                    """);
            harness.reload();
            assertEquals(12, harness.recorder.valueOf("after"), "synced data must be visible to the new generation");

            CompoundTag staleTag = new CompoundTag();
            staleTag.putInt("mana", 99);
            PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 1, staleTag));
            assertEquals(mirrorTag, PDataSyncService.clientMirrorById(7),
                    "stale revision must stay rejected regardless of generation changes");
        }
    }

    /** The server-side write face of PersistentDataJS (the dirty/syncer wiring) still points at the
     * same container after a reload. */
    @Test
    void persistentDataJSKeepsServingTheSameContainerAcrossReloads() throws Exception {
        try (ManagerHarness harness = new ManagerHarness(ScriptType.SERVER)) {
            AtomicInteger dirty = new AtomicInteger();
            PersistentDataJS pdata = new PersistentDataJS(
                    () -> EntityPDataStore.get().get(42, EntityExtension.NEKO_PDATA_KEY),
                    tag -> EntityPDataStore.get().set(42, EntityExtension.NEKO_PDATA_KEY, tag),
                    dirty::incrementAndGet,
                    () -> {});
            pdata.putInt("k", 1);
            assertEquals(1, dirty.get());

            harness.reload(); // A transaction reload with no script change also runs the full candidate/commit path

            pdata.putInt("k", 2);
            assertEquals(2, dirty.get(), "the write face keeps working after reload");
//? if >=26 {
            assertEquals(2, EntityPDataStore.get().get(42, EntityExtension.NEKO_PDATA_KEY).getIntOr("k", -1),
                    "and keeps hitting the same container");
//?} else {
            /*assertEquals(2, EntityPDataStore.get().get(42, EntityExtension.NEKO_PDATA_KEY).getInt("k"),
                    "and keeps hitting the same container");
*///?}
        }
    }
}
