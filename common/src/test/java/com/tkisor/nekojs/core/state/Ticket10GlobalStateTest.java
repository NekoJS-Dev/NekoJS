package com.tkisor.nekojs.core.state;

import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.script.ScriptEnvironmentFactory;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Engine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Exercises per-type `global` and cross-type `shared` state across reloads. Scripts
/// observe the candidate view; the root stores expose what has actually committed.
class Ticket10GlobalStateTest {

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void cleanScriptDirs() throws Exception {
        for (ScriptType type : ScriptType.values()) {
            Path dir = ScriptTypeEnv.scriptsDir(type);
            if (dir == null) continue;
            Files.createDirectories(dir);
            try (var stream = Files.list(dir)) {
                for (Path path : stream.toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    @AfterEach
    void cleanScriptDirsAfter() throws Exception {
        for (ScriptType type : ScriptType.values()) {
            Path dir = ScriptTypeEnv.scriptsDir(type);
            if (dir == null) continue;
            Files.createDirectories(dir);
            try (var stream = Files.list(dir)) {
                for (Path path : stream.toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }


    public static final class Marker {
        public final List<String> hits = new ArrayList<>();

        public void hit(String tag) {
            hits.add(tag);
        }

        public int countOf(String prefix) {
            return (int) hits.stream().filter(h -> h.startsWith(prefix)).count();
        }

        public Optional<String> first(String prefix) {
            return hits.stream().filter(h -> h.startsWith(prefix)).findFirst();
        }
    }

    /// Lets test scripts access committed state directly and register candidate plans.
    public static final class StateTool {
        private final GlobalStateStores stores;
        private final Marker marker;

        StateTool(GlobalStateStores stores, Marker marker) {
            this.stores = stores;
            this.marker = marker;
        }

        private GlobalStore store(String scope) {
            return switch (scope) {
                case "shared" -> stores.sharedStore();
                case "startup" -> stores.storeFor(ScriptType.STARTUP);
                case "server" -> stores.storeFor(ScriptType.SERVER);
                case "client" -> stores.storeFor(ScriptType.CLIENT);
                case "test" -> stores.storeFor(ScriptType.TEST);
                default -> throw new IllegalArgumentException("unknown scope: " + scope);
            };
        }

        /// Bypasses pending writes to read the committed value.
        public String read(String scope, String key) {
            Object value = store(scope).get(key);
            return value == null ? null : String.valueOf(value);
        }

        /// Simulates an independent writer updating the committed store.
        public void write(String scope, String key, String value) {
            store(scope).put(key, value);
        }

        /// Injects a preflight conflict or failure, a publish failure, or a successful plan.
        public boolean plan(String domain, String mode) {
            Context current = Context.getCurrent();
            return ScriptManager.registerCandidatePlan(current, new CandidateStatePlan() {
                @Override public String domain() { return domain; }
                @Override public void preflight() {
                    if ("fail-preflight".equals(mode)) {
                        throw new IllegalStateException("plan preflight boom: " + domain);
                    }
                    if ("other-writer-preflight".equals(mode)) {
                        // Only the locked recheck at commit can catch a write after initial validation.
                        stores.sharedStore().put("backstopKey", "other-writer");
                    }
                }
                @Override public void publish() {
                    if ("publish-throw".equals(mode)) {
                        throw new IllegalStateException("plan publish boom: " + domain);
                    }
                    marker.hit("plan-published:" + domain);
                }
            });
        }
    }

    private static final class StubPluginRuntime implements IPluginRuntime {
        private final Marker marker;
        private final StateTool state;

        StubPluginRuntime(Marker marker, StateTool state) {
            this.marker = marker;
            this.state = state;
        }

        @Override
        public Map<String, Binding> bindings(ScriptType type) {
            return Map.of(
                    "Marker", Binding.of("Marker", marker),
                    "State", Binding.of("State", state));
        }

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

    /// Runs several script types against one root using Graal.
    static final class Harness implements AutoCloseable {
        final Engine engine = Engine.newBuilder().build();
        final GlobalStateStores stores = new GlobalStateStores();
        final Marker marker = new Marker();
        final StateTool state = new StateTool(stores, marker);
        final StubPluginRuntime pluginRuntime = new StubPluginRuntime(marker, state);
        final Map<ScriptType, ScriptManager> managers = new EnumMap<>(ScriptType.class);

        Harness() {
            NekoJSPaths paths = NekoJSPaths.get();
            SandboxConfig config = testConfig();
            DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
            NekoCoreContext core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
            ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
            NekoModulePipelineCache cache = NekoModuleTestFixtures
                    .newCache(paths, compilers, config);
            NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(
                    core, paths, pluginRuntime, cache);
            ScriptEnvironmentFactory environmentFactory = new ScriptEnvironmentFactory(
                    ScriptEventBridge.EMPTY, pluginRuntime, sandboxFactory, stores);
            for (ScriptType type : ScriptType.values()) {
                managers.put(type, new ScriptManager(type, ScriptEventBridge.EMPTY, pluginRuntime,
                        newPropertyRegistry(), tracker, paths, config, environmentFactory, List.of(), cache));
            }
        }

        ScriptManager managerOf(ScriptType type) {
            return managers.get(type);
        }

        void writeScript(ScriptType type, String fileName, String source) throws Exception {
            Path dir = ScriptTypeEnv.scriptsDir(type);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(fileName), source);
        }

        void load(ScriptType type) {
            managerOf(type).discoverScripts();
            managerOf(type).loadScripts();
        }

        void reload(ScriptType type) {
            managerOf(type).reloadScripts();
        }

        void runTests() {
            managerOf(ScriptType.TEST).runTestScripts();
        }

        @Override
        public void close() {
            for (ScriptManager manager : managers.values()) {
                try {
                    manager.close();
                } catch (Throwable ignored) {
                }
            }
            engine.close();
        }
    }

    private static SandboxConfig testConfig() {
        return new SandboxConfig(false, false, false, false, true, true, false, true);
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

    @Test
    void sameTypeFilesShareGlobalAndAllFourTypesReadBackIndependentValues() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.STARTUP, "entry.js",
                    "global.same = 'startup'");
            harness.writeScript(ScriptType.SERVER, "a.js",
                    "global.count = (global.count || 0) + 1; global.same = 'server'");
            harness.writeScript(ScriptType.SERVER, "b.js",
                    "global.count = (global.count || 0) + 10; Marker.hit('b-sees-a:' + global.same)");
            harness.writeScript(ScriptType.CLIENT, "entry.js",
                    "global.same = 'client'; Marker.hit('client-sees-server:' + (typeof global.count))");
            harness.writeScript(ScriptType.TEST, "entry.js",
                    "global.same = 'test'");

            harness.load(ScriptType.STARTUP);
            harness.load(ScriptType.SERVER);
            harness.load(ScriptType.CLIENT);
            harness.runTests();

            // The second file reads the first file's writes in the same script type.
            assertEquals("b-sees-a:server", harness.marker.first("b-sees-a").orElseThrow(),
                    "second file of the same type must see the first file's global writes");
            assertEquals("client-sees-server:undefined", harness.marker.first("client-sees-server").orElseThrow(),
                    "CLIENT must not observe SERVER's private global (per-type backing store)");

            assertEquals("startup", harness.stores.storeFor(ScriptType.STARTUP).get("same"));
            assertEquals("server", harness.stores.storeFor(ScriptType.SERVER).get("same"));
            assertEquals("client", harness.stores.storeFor(ScriptType.CLIENT).get("same"));
            assertEquals("test", harness.stores.storeFor(ScriptType.TEST).get("same"));
            assertEquals(11, harness.stores.storeFor(ScriptType.SERVER).get("count"),
                    "same-type multi-file accumulation");
        }
    }

    @Test
    void candidateReadsYourWritesAndSuccessfulCommitPublishes() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js",
                    "global.keep = 'v1'; global.a = 1; global.b = 2");
            harness.load(ScriptType.SERVER);

            // The candidate can read both pending writes and previously committed values.
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.ryw = 'cand'
                    Marker.hit('ryw:' + global.ryw)
                    Marker.hit('sees-committed:' + global.keep)
                    Marker.hit('sees-committed-a:' + global.a)
                    """);
            harness.reload(ScriptType.SERVER);

            assertEquals("ryw:cand", harness.marker.first("ryw").orElseThrow(),
                    "candidate must read back its own top-level writes (read-your-writes)");
            assertEquals("sees-committed:v1", harness.marker.first("sees-committed").orElseThrow(),
                    "candidate must see the previous generation's committed values");
            assertEquals("cand", harness.stores.storeFor(ScriptType.SERVER).get("ryw"),
                    "successful commit publishes the candidate write set");

            // A failed candidate publishes none of its top-level assignments, deletions or clears.
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.a = 99
                    delete global.b
                    global.clear()
                    global.c = 3
                    Marker.hit('cand-sees-clear:' + (typeof global.a) + ':' + (typeof global.keep))
                    throw Error('candidate rejected after state mutations')
                    """);
            NekoReloadException failure = assertThrows(NekoReloadException.class,
                    () -> harness.reload(ScriptType.SERVER),
                    "a candidate rejected after state mutations must fail the reload");
            assertEquals(ReloadPhase.EXECUTION, failure.report().phase(), failure.report().describe());

            assertEquals(1, harness.stores.storeFor(ScriptType.SERVER).get("a"),
                    "failed candidate's set must be discarded");
            assertEquals(2, harness.stores.storeFor(ScriptType.SERVER).get("b"),
                    "failed candidate's delete must be discarded");
            assertEquals(4, harness.stores.storeFor(ScriptType.SERVER).size(),
                    "failed candidate's clear must be discarded; old keys intact");
            assertNull(harness.stores.storeFor(ScriptType.SERVER).get("c"),
                    "writes after clear in the failed candidate must not publish");
            assertEquals("ryw:cand", harness.marker.first("ryw").orElseThrow()); // marker untouched

            harness.writeScript(ScriptType.SERVER, "entry.js", "global.keep = 'v3'");
            harness.reload(ScriptType.SERVER);
            assertEquals("v3", harness.stores.storeFor(ScriptType.SERVER).get("keep"));
        }
    }

    @Test
    void awaitedTimerRejectionPrecedesStatePlanningWhileResolutionStillChecksConflicts() throws Exception {
        try (Harness harness = new Harness()) {
            var type = ScriptType.SERVER;
            harness.writeScript(type, "entry.mjs", "global.k = 'old'");
            harness.load(type);
            var manager = harness.managerOf(type);
            var old = manager.activeContextForPackOwner();
            long generation = manager.generationId();
            harness.writeScript(type, "values.mjs", "export const value = 7");
            for (boolean reject : List.of(true, false)) {
                harness.marker.hits.clear();
                harness.writeScript(type, "entry.mjs", """
                        Marker.hit('A')
                        const { value } = await import('./values.mjs')
                        Marker.hit('B:' + value)
                        global.k = 'candidate'
                        shared.backstopKey = 'candidate'
                        State.plan('awaited', 'other-writer-preflight')
                        const result = await new Promise((resolve, reject) => {
                            setTimeout(() => {
                                Marker.hit('C')
                                %s
                            }, 0)
                        })
                        Marker.hit('D:' + result)
                        """.formatted(reject ? "reject(new Error('explicit rejection'))" : "resolve(value + 1)"));
                var failure = assertThrows(NekoReloadException.class, () -> harness.reload(type));
                var report = failure.report();
                if (reject) {
                    assertEquals(ReloadPhase.EXECUTION, report.phase(), report::describe);
                    assertTrue(report.describe().contains("explicit rejection"), report::describe);
                    assertEquals(List.of("A", "B:7", "C"), harness.marker.hits, report::describe);
                    assertNull(harness.stores.sharedStore().get("backstopKey"));
                } else {
                    assertEquals("global-write-conflict", report.domain(), report::describe);
                    assertEquals(List.of("A", "B:7", "C", "D:8"), harness.marker.hits, report::describe);
                    assertEquals("other-writer", harness.stores.sharedStore().get("backstopKey"));
                }
                assertSame(old, manager.activeContextForPackOwner());
                assertEquals(generation, manager.generationId());
                assertEquals("old", old.eval("js", "global.k").asString());
            }
        }
    }

    @Test
    void failedCandidateDiscardsReplacementsButRetainsInPlaceChangesToSharedReferences() throws Exception {
        try (Harness harness = new Harness()) {
            var type = ScriptType.SERVER;
            var store = harness.stores.storeFor(type);
            var host = new java.util.LinkedHashMap<>(Map.of("v", "a"));
            store.put("host", host);
            harness.writeScript(type, "entry.js", "global.box = {v: 'a'}; global.replaced = {v: 'a'}");
            harness.load(type);
            var old = harness.managerOf(type).activeContextForPackOwner();
            Object guest = store.get("box");
            long version = store.keyVersion("box");
            harness.writeScript(type, "entry.js", """
                    global.box.v = 'c'
                    global.host.v = 'c'
                    global.replaced = {v: 'b'}
                    Marker.hit([global.box.v, global.host.v, global.replaced.v].join(','))
                    State.plan('r5', 'fail-preflight')
                    """);
            var report = assertThrows(NekoReloadException.class, () -> harness.reload(type)).report();
            assertEquals(ReloadPhase.STATE_PLAN, report.phase(), report::describe);
            assertEquals("state-plan-preflight:r5", report.domain(), report::describe);
            assertEquals(List.of("c,c,b"), harness.marker.hits);
            assertSame(old, harness.managerOf(type).activeContextForPackOwner());
            assertSame(guest, store.get("box"));
            assertEquals(version, store.keyVersion("box"));
            assertEquals("c", host.get("v"));
            assertEquals("c,c,a", old.eval("js", "[global.box.v, global.host.v, global.replaced.v].join(',')").asString());
        }
    }

    @Test
    void writesThroughAnOlderViewConflictOnlyAfterCapturingTheCandidatesBaseline() throws Exception {
        for (boolean candidateFirst : List.of(true, false)) {
            try (Harness harness = new Harness()) {
                var type = ScriptType.SERVER;
                harness.writeScript(type, "entry.js", "global.x = 'a'; shared.ref = global");
                harness.load(type);
                var old = harness.managerOf(type).activeContextForPackOwner();
                var store = harness.stores.storeFor(type);
                assertSame(old.eval("js", "global").asHostObject(), harness.stores.sharedStore().get("ref"));
                long version = store.keyVersion("x");
                harness.writeScript(type, "entry.js", """
                        %s
                        Marker.hit(global.x + ',' + shared.ref.x)
                        State.plan('r5', 'fail-preflight')
                        """.formatted(candidateFirst ? "global.x = 'b'; shared.ref.x = 'c'" : "shared.ref.x = 'c'; global.x = 'b'"));
                var report = assertThrows(NekoReloadException.class, () -> harness.reload(type)).report();
                assertEquals(ReloadPhase.STATE_PLAN, report.phase(), report::describe);
                assertEquals(candidateFirst ? "global-write-conflict" : "state-plan-preflight:r5",
                        report.domain(), report::describe);
                assertEquals(List.of("b,c"), harness.marker.hits);
                assertEquals(version + 1, store.keyVersion("x"));
                assertEquals("c", old.eval("js", "global.x").asString());
            }
        }
    }

    @Test
    void otherWriterDuringCandidacyConflictsWithoutLosingTheOtherWriterValue() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", "global.k = 'base'");
            harness.load(ScriptType.SERVER);

            // Commit a competing write after the candidate has captured the key's version.
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.k = 'cand'
                    State.write('server', 'k', 'other')
                    """);
            NekoReloadException failure = assertThrows(NekoReloadException.class,
                    () -> harness.reload(ScriptType.SERVER),
                    "another writer committing the same managed key during candidacy must fail the candidate");
            assertEquals(ReloadPhase.STATE_PLAN, failure.report().phase(),
                    "conflict must be reported at the joint state-plan phase: " + failure.report().describe());
            assertEquals("global-write-conflict", failure.report().domain(),
                    failure.report().describe());
            assertEquals("other", harness.stores.storeFor(ScriptType.SERVER).get("k"),
                    "the other writer's committed value must be retained (no lost write);"
                            + " the candidate's stale write must not overwrite it");
        }
    }

    @Test
    void crossTypeSamePrivateKeyDoesNotConflict() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", "");
            harness.load(ScriptType.SERVER);
            harness.load(ScriptType.CLIENT);

            // Identical keys in separate script types have independent versions.
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.k = 'server'
                    State.write('client', 'k', 'client')
                    """);
            harness.reload(ScriptType.SERVER);

            assertEquals("server", harness.stores.storeFor(ScriptType.SERVER).get("k"));
            assertEquals("client", harness.stores.storeFor(ScriptType.CLIENT).get("k"),
                    "cross-type same private key must not conflict (separate backing stores)");
        }
    }

    @Test
    void sharedCompetingWriteFailsTheCandidateAndKeepsTheCompetingValue() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", "");
            harness.load(ScriptType.SERVER);

            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    shared.handoff = 'server-cand'
                    State.write('shared', 'handoff', 'client-won')
                    """);
            NekoReloadException failure = assertThrows(NekoReloadException.class,
                    () -> harness.reload(ScriptType.SERVER),
                    "competing writes on the explicit shared entry must be detected");
            assertEquals("global-write-conflict", failure.report().domain(), failure.report().describe());
            assertEquals("client-won", harness.stores.sharedStore().get("handoff"),
                    "the competing committed value stays; the candidate's shared write is not published");
        }
    }

    @Test
    void candidateWritingBothGlobalAndSharedCommitsJointlyOrNotAtAll() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", "");
            harness.load(ScriptType.SERVER);

            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.joint = 'g'
                    shared.joint = 's'
                    State.plan('joint-fixture', 'fail-preflight')
                    """);
            NekoReloadException failure = assertThrows(NekoReloadException.class,
                    () -> harness.reload(ScriptType.SERVER),
                    "a failing joined plan must fail the whole candidate");
            assertEquals("state-plan-preflight:joint-fixture", failure.report().domain(),
                    failure.report().describe());
            assertNull(harness.stores.storeFor(ScriptType.SERVER).get("joint"),
                    "private global write set must not publish (joint failure)");
            assertNull(harness.stores.sharedStore().get("joint"),
                    "shared write set must not publish (joint failure) — no half commit");

            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.joint = 'g'
                    shared.joint = 's'
                    Marker.hit('candidate-sees-both:' + global.joint + ':' + shared.joint)
                    """);
            harness.reload(ScriptType.SERVER);
            assertEquals("g", harness.stores.storeFor(ScriptType.SERVER).get("joint"));
            assertEquals("s", harness.stores.sharedStore().get("joint"));
            assertEquals("candidate-sees-both:g:s", harness.marker.first("candidate-sees-both").orElseThrow());
        }
    }

    @Test
    void candidateStatePlanBoundaryJoinsJointPreflightAndJointOutcome() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", "");
            harness.load(ScriptType.SERVER);

            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.p = 'p'
                    State.plan('passing-plan', 'pass')
                    """);
            harness.reload(ScriptType.SERVER);
            assertEquals("p", harness.stores.storeFor(ScriptType.SERVER).get("p"));
            assertEquals(1, harness.marker.countOf("plan-published:passing-plan"),
                    "a passing plan's publish must run exactly once at the commit point");

            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.p2 = 'p2'
                    shared.p2 = 's2'
                    State.plan('test-plan', 'fail-preflight')
                    """);
            NekoReloadException preflightFailure = assertThrows(NekoReloadException.class,
                    () -> harness.reload(ScriptType.SERVER));
            assertEquals(ReloadPhase.STATE_PLAN, preflightFailure.report().phase());
            assertEquals("state-plan-preflight:test-plan", preflightFailure.report().domain(),
                    preflightFailure.report().describe());
            assertNull(harness.stores.storeFor(ScriptType.SERVER).get("p2"));
            assertNull(harness.stores.sharedStore().get("p2"));
            assertEquals(1, harness.marker.countOf("plan-published:passing-plan"),
                    "the failing candidate must not publish any plan");

            // A plan that throws during publication is responsible for its own partial effects.
            // The candidate's store writes must still be withheld.
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.p3 = 'p3'
                    State.plan('publish-violator', 'publish-throw')
                    """);
            NekoReloadException publishFailure = assertThrows(NekoReloadException.class,
                    () -> harness.reload(ScriptType.SERVER));
            assertEquals("state-plan-publish:publish-violator", publishFailure.report().domain(),
                    publishFailure.report().describe());
            assertNull(harness.stores.storeFor(ScriptType.SERVER).get("p3"),
                    "global/shared write sets must stay unpublished when a plan violates publish");

            // A competing write during preflight must be detected at commit.
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    shared.backstopKey = 'cand'
                    State.plan('sneaky-writer', 'other-writer-preflight')
                    """);
            NekoReloadException backstop = assertThrows(NekoReloadException.class,
                    () -> harness.reload(ScriptType.SERVER),
                    "a writer sneaking in between STATE_PLAN and commit must be caught by the locked re-validation");
            assertEquals("global-write-conflict", backstop.report().domain(), backstop.report().describe());
            assertEquals("other-writer", harness.stores.sharedStore().get("backstopKey"),
                    "the sneaking writer's committed value is retained; candidate write not published");
        }
    }

    @Test
    void rootOwnedStateSurvivesReloadAndStopCycleAndIsReleasedByRootClose() throws Exception {
        Engine engine = Engine.newBuilder().build();
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = testConfig();
        Marker marker = new Marker();
        GlobalStateStores standalone = new GlobalStateStores();
        StateTool state = new StateTool(standalone, marker);
        StubPluginRuntime pluginRuntime = new StubPluginRuntime(marker, state);
        DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
        NekoCoreContext core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        NekoModulePipelineCache cache = NekoModuleTestFixtures
                .newCache(paths, compilers, config);
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(
                core, paths, pluginRuntime, cache);
        NekoRuntimeRoot root = new NekoRuntimeRoot(core, pluginRuntime, ScriptEventBridge.EMPTY,
                newPropertyRegistry(), sandboxFactory, cache);
        try {
            Files.createDirectories(ScriptTypeEnv.scriptsDir(ScriptType.STARTUP));

            assertTrue(root.globalState().storeFor(ScriptType.SERVER).isEmpty(),
                    "a fresh root must start with empty global state");
            assertTrue(root.globalState().sharedStore().isEmpty());

            // Write the script before discover and load, because loadScripts consumes the list from discover
            Path serverDir = ScriptTypeEnv.scriptsDir(ScriptType.SERVER);
            Files.writeString(serverDir.resolve("entry.js"),
                    "global.retained = (global.retained || 0) + 1; shared.anchor = 'root-one'");
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
            root.scriptManagerOf(ScriptType.SERVER).loadScripts();
            assertEquals(1, root.globalState().storeFor(ScriptType.SERVER).get("retained"));

            // The script increments the value retained across generation changes.
            root.reload(ScriptType.SERVER);
            assertEquals(2, root.globalState().storeFor(ScriptType.SERVER).get("retained"),
                    "generation close must not clear root-level state (reloaded script read the"
                            + " retained value and incremented it)");
            assertEquals("root-one", root.globalState().sharedStore().get("anchor"));

            // An empty world-listener cleanup must leave root state intact.
            root.scriptManagerOf(ScriptType.SERVER).clearWorldPackListeners(List.of());
            root.scriptManagerOf(ScriptType.SERVER).discoverScripts();
            assertEquals(2, root.globalState().storeFor(ScriptType.SERVER).get("retained"),
                    "server stop / world switch must not clear global/shared");

            root.reload(ScriptType.SERVER);
            assertEquals(3, root.globalState().storeFor(ScriptType.SERVER).get("retained"),
                    "reloaded scripts must see and keep incrementing the retained value");

            // Closing the root empties existing store references and blocks new lookups.
            GlobalStore serverStoreRef = root.globalState().storeFor(ScriptType.SERVER);
            GlobalStore sharedStoreRef = root.globalState().sharedStore();
            root.closeSilently();
            assertTrue(root.globalState().isClosed(), "root close must release the state domain");
            assertTrue(sharedStoreRef.isEmpty(), "released stores must not retain entries");
            assertTrue(serverStoreRef.isEmpty(), "released stores must not retain entries");
            assertEquals("3-is-gone", sharedStoreRef.containsKey("anchor")
                    ? "still-there" : "3-is-gone");
            assertThrows(IllegalStateException.class,
                    () -> root.globalState().storeFor(ScriptType.SERVER),
                    "acquiring stores from a released root must be explicitly rejected");

            Engine engine2 = Engine.newBuilder().build();
            DefaultErrorTracker tracker2 = new DefaultErrorTracker(paths, config);
            NekoCoreContext core2 = new NekoCoreContext(engine2, config, new ClassFilter(config), tracker2);
            ScriptCompilerRegistry compilers2 = ScriptCompilersPoint.createBundledRegistry();
            NekoModulePipelineCache cache2 = NekoModuleTestFixtures
                    .newCache(paths, compilers2, config);
            NekoRuntimeRoot root2 = new NekoRuntimeRoot(core2, pluginRuntime, ScriptEventBridge.EMPTY,
                    newPropertyRegistry(), new NekoSandboxFactory(core2, paths,
                    pluginRuntime, cache2), cache2);
            try {
                assertTrue(root2.globalState().storeFor(ScriptType.SERVER).isEmpty(),
                        "a second independent root must start empty (no cross-root state bleed)");
                assertNull(root2.globalState().sharedStore().get("anchor"),
                        "the closed root's shared state must not leak into a new root");
            } finally {
                root2.closeSilently();
                engine2.close();
            }
        } finally {
            root.closeSilently();
            engine.close();
        }
    }

    @Test
    void storedGuestFunctionsExpireWithTheirGenerationWhileHostValuesSurvive() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.fn = function () { return 42 }
                    global.helper = 7
                    Marker.hit('v1-fn:' + typeof global.fn)
                    """);
            harness.load(ScriptType.SERVER);
            assertEquals("v1-fn:function", harness.marker.first("v1-fn").orElseThrow());
            assertNotNull(harness.stores.storeFor(ScriptType.SERVER).get("fn"),
                    "guest function is stored while its generation is alive");

            // The candidate can still read guest values until the old generation closes at commit.
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    Marker.hit('candidate-sees-live-old-gen:' + (typeof global.fn))
                    """);
            harness.reload(ScriptType.SERVER);
            assertEquals("candidate-sees-live-old-gen:function",
                    harness.marker.first("candidate-sees-live-old-gen").orElseThrow(),
                    "during candidate execution the old generation is still alive (committed reads)");
            assertNull(harness.stores.storeFor(ScriptType.SERVER).get("fn"),
                    "guest functions from the destroyed generation must expire at commit"
                            + " (no permanent keep-alive from being stored in the map)");

            // A file reload probes the new active generation without replacing it.
            harness.writeScript(ScriptType.SERVER, "probe.js", """
                    Marker.hit('v2-fn:' + (typeof global.fn))
                    Marker.hit('v2-helper:' + global.helper)
                    """);
            harness.managerOf(ScriptType.SERVER).reloadScriptFile("probe.js");
            assertEquals("v2-fn:undefined", harness.marker.first("v2-fn").orElseThrow(),
                    "post-commit reads must not see the destroyed generation's guest functions");
            assertEquals("v2-helper:7", harness.marker.first("v2-helper").orElseThrow(),
                    "host scalar values must survive reloads (root-level retention)");
        }
    }

    @Test
    void nestedMutationsAreNotDeepRolledBack() throws Exception {
        try (Harness harness = new Harness()) {
            // The active scripts mutate a nested object in place, outside the top-level write set.
            harness.writeScript(ScriptType.SERVER, "one.js", "global.box = { v: 1 }");
            harness.writeScript(ScriptType.SERVER, "two.js", """
                    global.box.v = 99
                    Marker.hit('nested-mutated:' + global.box.v)
                    """);
            harness.load(ScriptType.SERVER);
            assertEquals("nested-mutated:99", harness.marker.first("nested-mutated").orElseThrow());

            // The failing candidate writes a top-level key, not the nested object.
            harness.writeScript(ScriptType.SERVER, "one.js", """
                    global.doomed = 'cand'
                    throw Error('candidate rejected after state mutations')
                    """);
            Files.delete(ScriptTypeEnv.scriptsDir(ScriptType.SERVER).resolve("two.js"));
            assertThrows(NekoReloadException.class, () -> harness.reload(ScriptType.SERVER));
            assertNull(harness.stores.storeFor(ScriptType.SERVER).get("doomed"),
                    "top-level candidate write is discarded");

            // Discarding the candidate must not roll back the active generation's nested change.
            Files.delete(ScriptTypeEnv.scriptsDir(ScriptType.SERVER).resolve("one.js"));
            harness.writeScript(ScriptType.SERVER, "probe.js",
                    "Marker.hit('box-after-failed-candidate:' + global.box.v)");
            harness.managerOf(ScriptType.SERVER).reloadScriptFile("probe.js");
            assertEquals("box-after-failed-candidate:99",
                    harness.marker.first("box-after-failed-candidate").orElseThrow(),
                    "nested mutations are explicitly NOT deep-rolled-back by a failed candidate");
        }
    }

    @Test
    void globalIsTheStateContainerWhileGlobalThisStaysTheLanguageGlobal() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.lang = 'container'
                    Marker.hit('division:' + (global !== globalThis))
                    globalThis.lang = 'language-global'
                    Marker.hit('container-value:' + global.lang)
                    Marker.hit('language-value:' + globalThis.lang)
                    global.x_on_container = 1
                    Marker.hit('globalThis-clean:' + (typeof globalThis.x_on_container === 'undefined'))
                    Marker.hit('container-owns-global-name:' + (globalThis.global === global))
                    Marker.hit('module-internals-use-globalThis:' + (typeof globalThis.require === 'function' && typeof globalThis.__nekoNodeResolve === 'function'))
                    Marker.hit('require-intact:' + typeof require)
                    """);
            harness.load(ScriptType.SERVER);

            assertEquals("division:true", harness.marker.first("division").orElseThrow(),
                    "in the full NekoJS environment, global (state container) must differ from globalThis");
            assertEquals("container-value:container", harness.marker.first("container-value").orElseThrow());
            assertEquals("language-value:language-global", harness.marker.first("language-value").orElseThrow(),
                    "globalThis keeps independent language-global properties");
            assertEquals("globalThis-clean:true", harness.marker.first("globalThis-clean").orElseThrow(),
                    "container writes must not leak onto globalThis");
            assertEquals("container-owns-global-name:true",
                    harness.marker.first("container-owns-global-name").orElseThrow(),
                    "the binding install takes over the 'global' property name on globalThis for the"
                            + " state container (same takeover as the pre-1.2.0 binding; the Node shim's"
                            + " global===globalThis alias only holds in shim-only contexts)");
            assertEquals("module-internals-use-globalThis:true",
                    harness.marker.first("module-internals-use-globalThis").orElseThrow(),
                    "Node shim / module install and resolution keep using the correct language global"
                            + " object (globalThis), not the state container");
            assertEquals("require-intact:function", harness.marker.first("require-intact").orElseThrow());
            assertEquals("container", harness.stores.storeFor(ScriptType.SERVER).get("lang"),
                    "script writes on global go to the NekoJS state container, not globalThis");
        }
    }

    @Test
    void sameTypeUsageUnchangedAndLegacyCrossTypeFallbackIsGone() throws Exception {
        try (Harness harness = new Harness()) {
            harness.writeScript(ScriptType.SERVER, "entry.js", """
                    global.counter = (global.counter || 0) + 1
                    shared.cross = 'explicit'
                    """);
            harness.load(ScriptType.SERVER);
            harness.reload(ScriptType.SERVER);
            assertEquals(2, harness.stores.storeFor(ScriptType.SERVER).get("counter"),
                    "same-type global.foo usage is unchanged across reloads");

            // Only the explicit shared entry crosses script types.
            harness.writeScript(ScriptType.CLIENT, "entry.js", """
                    Marker.hit('legacy-implicit-gone:' + (typeof global.cross))
                    Marker.hit('explicit-shared:' + shared.cross)
                    """);
            harness.load(ScriptType.CLIENT);
            assertEquals("legacy-implicit-gone:undefined",
                    harness.marker.first("legacy-implicit-gone").orElseThrow(),
                    "the old implicit cross-type global fallback must not exist");
            assertEquals("explicit-shared:explicit",
                    harness.marker.first("explicit-shared").orElseThrow(),
                    "cross-type sharing goes through the explicit shared entry");
        }
    }

    @Test
    void stateDomainHasNoStaticStateAndNoSecondOwner() throws Exception {
        // Check these state classes for non-final static fields.
        for (Class<?> clazz : List.of(GlobalStateStores.class, GlobalStore.class,
                GenerationGlobals.class, GlobalView.class)) {
            for (Field field : clazz.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                assertFalse(Modifier.isStatic(modifiers) && !Modifier.isFinal(modifiers),
                        clazz.getSimpleName() + "." + field.getName()
                                + " must not be mutable static state (root-owned domain only)");
            }
        }
    }
}
