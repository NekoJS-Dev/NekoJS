package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.plugin.OwnedPlugin;
import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.api.surface.ApiRuntimeProvider;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.core.api.CoreManagedApiBootstrap;
import com.tkisor.nekojs.core.api.FrozenApiRegistrySet;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import com.tkisor.nekojs.api.plugin.NekoRuntimeAccess;

import static org.junit.jupiter.api.Assertions.*;

class ApiSurfaceBootstrapTest {

    private static final URI TEST_CODE_SOURCE = URI.create("file:///test-mod.jar");

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void resetStaticState() throws Exception {
        resetProbeBackendRegistry();
        resetNekoPluginRuntime();
    }

    private static void resetProbeBackendRegistry() throws Exception {
        Field inst = ProbeBackendRegistry.class.getDeclaredField("INSTANCE");
        inst.setAccessible(true);
        inst.set(null, null);
    }

    @org.junit.jupiter.api.AfterAll
    static void resetNekoPluginRuntime() throws Exception {
        Field current = NekoPluginRuntime.class.getDeclaredField("current");
        current.setAccessible(true);
        current.set(null, null);

        Field runtime = NekoRuntimeAccess.class.getDeclaredField("runtime");
        runtime.setAccessible(true);
        runtime.set(null, null);
    }

    @Test
    void legacyPluginBootstrapsOwnedWithCoreManagedSurface() {
        ScriptPropertyRegistry scriptProps = new ScriptPropertyRegistry.Impl();
        TestLegacyPlugin legacyPlugin = new TestLegacyPlugin();
        OwnedPlugin legacyOwned = new OwnedPlugin(
                new PluginIdentity("legacy:" + TestLegacyPlugin.class.getName(),
                        TestLegacyPlugin.class.getName(), TEST_CODE_SOURCE),
                legacyPlugin);

        NekoPluginRuntime runtime = NekoPluginRuntime.bootstrapOwned(List.of(legacyOwned), scriptProps);

        assertNotNull(runtime);
        ApiRuntimeProvider provider = runtime.apiRuntimeProvider();
        assertNotNull(provider, "Runtime should expose an API runtime provider");
        assertInstanceOf(FrozenApiRegistrySet.class, provider);
    }

    @Test
    void legacyPluginPublishingVersionedAndStableEventsBootstrapsOwnedWithoutInvalidOwner() {
        ScriptPropertyRegistry scriptProps = new ScriptPropertyRegistry.Impl();

        LegacyEventPublishingPlugin legacyPlugin = new LegacyEventPublishingPlugin();
        String rawLegacyOwner = "legacy:" + LegacyEventPublishingPlugin.class.getName();
        PluginIdentity legacyIdentity = new PluginIdentity(
                rawLegacyOwner, LegacyEventPublishingPlugin.class.getName(), TEST_CODE_SOURCE);
        OwnedPlugin legacyOwned = new OwnedPlugin(legacyIdentity, legacyPlugin);

        NekoPluginRuntime runtime = assertDoesNotThrow(
                () -> NekoPluginRuntime.bootstrapOwned(List.of(legacyOwned), scriptProps),
                "legacy:... OwnedPlugin publishing versioned/stable events must not fail with NEKO-4057");

        assertEquals(rawLegacyOwner, legacyIdentity.ownerId(),
                "PluginIdentity raw owner string must remain unchanged");
        String expectedNormalizedOwner = PluginOwnerIds.resolve(rawLegacyOwner, legacyPlugin);
        assertTrue(expectedNormalizedOwner.matches("[a-z0-9_.-]+"),
                "normalized module owner must satisfy [a-z0-9_.-]+");

        Set<String> moduleIds = runtime.moduleEventGroups().stream()
                .map(ModuleEventGroup::moduleId)
                .collect(Collectors.toSet());
        assertEquals(
                Set.of(
                        "nekojs:event/versioned/" + expectedNormalizedOwner,
                        "nekojs:event/stable/" + expectedNormalizedOwner),
                moduleIds,
                "bootstrapOwned must normalize legacy:... owner IDs for published module event groups");
    }

    @Test
    void bootstrapLegacyStillWorks() {
        ScriptPropertyRegistry scriptProps = new ScriptPropertyRegistry.Impl();
        TestLegacyPlugin legacyPlugin = new TestLegacyPlugin();

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(List.of(legacyPlugin), scriptProps);

        assertNotNull(runtime, "Legacy bootstrap must continue to work");
    }

    @Test
    void productionBootstrapPublishesPortableCoreInEveryScriptEnvironment() {
        NekoPluginRuntime runtime = NekoPluginRuntime.bootstrapOwned(
                List.of(), new ScriptPropertyRegistry.Impl());

        FrozenApiRegistrySet frozenSet = assertInstanceOf(FrozenApiRegistrySet.class, runtime.apiRuntimeProvider());
        assertFalse(frozenSet.coreSymbols().isEmpty());
        assertNotNull(runtime.managedApiImplementation(CoreManagedApiBootstrap.ID_GLOBAL));
        assertNotNull(runtime.managedApiImplementation(CoreManagedApiBootstrap.PLATFORM_GLOBAL));
        assertNotNull(runtime.managedApiImplementation(CoreManagedApiBootstrap.TEXT_GLOBAL));
        assertNotNull(runtime.managedApiImplementation(CoreManagedApiBootstrap.JSON_IO_GLOBAL));
        assertNotNull(runtime.managedApiImplementation(CoreManagedApiBootstrap.NBT_GLOBAL));

        for (ScriptType type : ScriptType.values()) {
            ApiRuntimeView view = runtime.apiRuntime(EnvironmentKey.current(type));
            assertNotNull(view, type.name());
            assertTrue(view.findSymbol(CoreManagedApiBootstrap.ID_GLOBAL).isPresent(), type.name());
            assertTrue(view.findSymbol(CoreManagedApiBootstrap.PLATFORM_GLOBAL).isPresent(), type.name());
            assertTrue(view.findSymbol(CoreManagedApiBootstrap.TEXT_GLOBAL).isPresent(), type.name());
            assertTrue(view.findSymbol(CoreManagedApiBootstrap.JSON_IO_GLOBAL).isPresent(), type.name());
            assertTrue(view.findSymbol(CoreManagedApiBootstrap.NBT_GLOBAL).isPresent(), type.name());
        }
    }

    private static class TestLegacyPlugin implements NekoJSPlugin {
    }

    private static final class LegacyEventPublishingPlugin implements NekoJSPlugin {
        @Override
        public void registerEvents(EventGroupRegistry registry) {
            EventGroup group = EventGroup.of("LegacyAddonEvents");
            group.server("loaded", Object.class, api -> {
                api.versioned();
                api.stable();
            });
            registry.register(group);
        }
    }
}
