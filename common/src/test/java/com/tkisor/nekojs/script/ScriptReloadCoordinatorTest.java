package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.ScriptId;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate.Decision;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.core.plugin.NekoPluginBootstrap;
import com.tkisor.nekojs.core.state.GlobalStateStores;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Engine;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScriptReloadCoordinatorTest {
    private static final ScriptType TYPE = ScriptType.SERVER;

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void fileReloadRetiresOnlyTheAffectedScopeAndFailureKeepsTheActiveGeneration() throws Exception {
        Path directory = Files.createDirectories(NekoJSPaths.get().serverScripts());
        Path entry = Files.createTempFile(directory, "coordinator-", ".js");
        try (Engine engine = Engine.newBuilder().build(); ScriptManager manager = manager(engine, entry)) {
            Files.writeString(entry, "globalThis.counter = 1;");
            manager.reloadScripts();
            var active = manager.activeContextForPackOwner();
            long generation = manager.generationId();
            String id = manager.discoveredScripts().getFirst().id.toString();
            var prior = new ScriptOwner(TYPE, active, id);
            var sibling = new ScriptOwner(TYPE, active, "nekojs:server/sibling.js");
            var releases = new ArrayList<String>();
            prior.scope().onClose(() -> releases.add("scope"));
            Files.writeString(entry, "globalThis.counter = 2;");
            var result = manager.reloadScriptFile(entry.getFileName().toString(), removed -> {
                assertEquals(Decision.REJECTED_REENTRANT, manager.requestReload());
                releases.add(removed);
            });
            assertEquals(List.of("scope", id), releases);
            assertEquals(FileReloadResult.Outcome.SUCCESS, result.outcome());
            assertEquals(2, active.eval("js", "globalThis.counter").asInt());
            assertFalse(prior.isActive());
            assertTrue(sibling.isActive());
            var replacement = new ScriptOwner(TYPE, active, id);
            assertTrue(replacement.isActive());

            Files.writeString(entry, "throw new Error('candidate failed');");
            var failure = assertThrows(NekoReloadException.class, manager::reloadScripts);
            assertEquals(ReloadPhase.EXECUTION, failure.report().phase());
            assertEquals(generation, manager.generationId());
            assertSame(active, manager.activeContextForPackOwner());
            assertTrue(replacement.isActive());
            assertTrue(sibling.isActive());

            Files.writeString(entry, "globalThis.counter = 3;");
            replacement.scope().onClose(manager::reloadScripts);
            var retirement = assertThrows(NekoReloadException.class, manager::reloadScripts);
            assertEquals("reload-rejected:REJECTED_REENTRANT", retirement.report().domain());
            assertEquals(generation + 1, manager.generationId());
            var committed = manager.activeContextForPackOwner();
            assertSame(manager, ScriptManager.from(committed));
            assertEquals(3, committed.eval("js", "globalThis.counter").asInt());
            assertFalse(replacement.isActive());
            assertFalse(sibling.isActive());
        } finally {
            Files.deleteIfExists(entry);
        }
    }

    @Test
    void worldCleanupIsPrefixScopedAndThrowingCloseStillUnbindsTheContext() throws Exception {
        Path directory = Files.createDirectories(NekoJSPaths.get().serverScripts());
        Path entry = Files.createTempFile(directory, "coordinator-", ".js");
        try (Engine engine = Engine.newBuilder().build(); ScriptManager manager = manager(engine, entry)) {
            manager.reloadScripts();
            var active = manager.activeContextForPackOwner();
            var pack = new ScriptPack("world", "world", "1", ScriptPackScope.WORLD, directory, true, null);
            var world = new ScriptOwner(TYPE, active, pack.scriptIdPrefix(TYPE) + "entry.js");
            var sibling = new ScriptOwner(TYPE, active, "nekojs:server/worldpacks/world2/entry.js");
            manager.clearWorldPackListeners(List.of(pack));
            assertFalse(world.isActive());
            assertTrue(sibling.isActive());
            var failure = new IllegalStateException("scope close failed");
            sibling.scope().onClose(() -> { throw failure; });
            assertSame(failure, assertThrows(IllegalStateException.class, manager::close));
            assertFalse(sibling.isActive());
            assertTrue(manager.isClosed());
            assertNull(ScriptContextRegistry.scriptTypeOf(active));
            assertThrows(IllegalStateException.class, () -> ScriptManager.from(active));
            assertEquals(Decision.REJECTED_CLOSED, manager.requestReload());
        } finally {
            Files.deleteIfExists(entry);
        }
    }

    private static ScriptManager manager(Engine engine, Path entry) {
        var paths = NekoJSPaths.get();
        var config = SandboxConfig.defaultConfig();
        var tracker = new DefaultErrorTracker(paths, config);
        var properties = new ScriptPropertyRegistry.Impl();
        properties.register(ScriptProperty.AFTER);
        properties.register(ScriptProperty.MODLOADED);
        properties.register(ScriptProperty.DISABLE);
        properties.register(ScriptProperty.PRIORITY);
        var plugins = NekoPluginBootstrap.bootstrap(List.of(), properties);
        var core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
        var compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        var cache = NekoModuleTestFixtures.newCache(paths, compilers, config);
        var sandbox = new NekoSandboxFactory(core, paths, compilers, plugins, cache);
        var factory = new ScriptEnvironmentFactory(ScriptEventBridge.EMPTY, plugins, sandbox, new GlobalStateStores());
        var manager = new ScriptManager(TYPE, ScriptEventBridge.EMPTY, plugins, properties,
                tracker, paths, config, factory, List.of(), cache);
        var id = ScriptId.of("nekojs", "server/" + entry.getFileName());
        manager.configurePackPartition("coordinator", () -> List.of(new ScriptContainer(id, TYPE, entry, properties)));
        return manager;
    }
}
