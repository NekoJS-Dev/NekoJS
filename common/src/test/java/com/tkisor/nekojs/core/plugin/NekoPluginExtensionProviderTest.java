package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Smoke test for [NekoExtensionProvider]: verifies that third-party plugins can register custom
/// extension points that run alongside built-in points.
///
/// - During bootstrap, the custom point registered by the provider collects every plugin in list
///   order, including the one that defines it.
/// - Duplicate custom ids or collisions with built-in `nekojs:*` ids fail fast with
///   [IllegalArgumentException].
/// - After the registration window freezes, the registry rejects late registration with
///   [IllegalStateException].
class NekoPluginExtensionProviderTest {

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void resetProbeBackendRegistry() throws Exception {
        Field inst = ProbeBackendRegistry.class.getDeclaredField("INSTANCE");
        inst.setAccessible(true);
        inst.set(null, null);
    }

    @Test
    void customExtensionPointCollectsEveryPluginIncludingItsDefiner() {
        RecordingProviderPlugin provider = new RecordingProviderPlugin();
        NekoJSPlugin plain = new PlainPlugin();

        NekoPluginBootstrap.bootstrap(List.of(provider, plain), new ScriptPropertyRegistry.Impl());

        assertEquals(List.of("RecordingProviderPlugin", "PlainPlugin"), provider.collected,
                "custom extension point must collect every plugin in list order, definer included");
    }

    @Test
    void duplicateCustomIdFailsBootstrap() {
        NekoExtensionProvider first = registry -> registry.register(point("test:duplicate"));
        NekoExtensionProvider second = registry -> registry.register(point("test:duplicate"));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> NekoPluginBootstrap.bootstrap(List.of(first, second), new ScriptPropertyRegistry.Impl()));
        assertTrue(ex.getMessage().contains("test:duplicate"),
                "conflict message must name the offending id, got: " + ex.getMessage());
    }

    @Test
    void customIdCollidingWithBuiltInIdFailsBootstrap() {
        NekoExtensionProvider intruder = registry -> registry.register(point("nekojs:bindings"));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> NekoPluginBootstrap.bootstrap(List.of(intruder), new ScriptPropertyRegistry.Impl()));
        assertTrue(ex.getMessage().contains("nekojs:bindings"),
                "built-in ids are reserved, got: " + ex.getMessage());
    }

    @Test
    void registryIsFrozenAfterBootstrapAndRejectsLateRegistration() {
        AtomicReference<NekoExtensionRegistry> captured = new AtomicReference<>();
        NekoExtensionProvider provider = captured::set;

        NekoPluginBootstrap.bootstrap(List.of(provider), new ScriptPropertyRegistry.Impl());

        NekoExtensionRegistry registry = captured.get();
        assertThrows(IllegalStateException.class, () -> registry.register(point("test:late")),
                "registration window closes once collectExtensions freezes the registry");
    }

    @Test
    void providerViewClosesImmediatelyWhenCallbackReturnsBeforeFreeze() {
        AtomicReference<NekoExtensionRegistry> escapedView = new AtomicReference<>();
        NekoExtensionProvider first = escapedView::set;
        NekoExtensionProvider second = registry -> {
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> escapedView.get().register(point("test:escaped")),
                    "escaped view must be rejected as soon as the first provider callback returns");
            assertTrue(ex.getMessage().contains("test:escaped"),
                    "error message must name the rejected point, got: " + ex.getMessage());
            registry.register(point("test:second-ok"));
        };

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(first, second), new ScriptPropertyRegistry.Impl());

        assertTrue(runtime.extensionProducts().containsKey("test:second-ok"),
                "the second provider's own view must still be open before freeze");
    }

    private static NekoExtensionPoint<?> point(String id) {
        return NekoExtensionPoint.builder(id)
                .initializer(context -> context)
                .collector((plugin, context) -> {
                })
                .finisher(context -> context)
                .build();
    }

    /// Implements NekoJSPlugin and NekoExtensionProvider: registers "test:custom" and records
    /// the collected plugin class names.
    private static final class RecordingProviderPlugin implements NekoExtensionProvider {
        final List<String> collected = new ArrayList<>();
        public void registerPluginExtensionPoints(NekoExtensionRegistry registry) {
            registry.register(NekoExtensionPoint.builder("test:custom")
                    .initializer(context -> context)
                    .collector((plugin, context) -> collected.add(plugin.getClass().getSimpleName()))
                    .finisher(context -> context)
                    .build());
        }
    }

    /** Plain plugin (not a provider): the custom point also collects plugins that do not define it. */
    private static final class PlainPlugin implements NekoJSPlugin {
    }
}
