package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.plugin.NekoExtensionContext;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.api.plugin.Sealable;
import com.tkisor.nekojs.api.surface.LegacyGlobalReservation;
import com.tkisor.nekojs.core.module.NodeModuleRegister;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Engine semantics of the self-contained extension point shape (`initializer` / `collector` /
/// `finisher` / handle), immutable staged builder contracts, and point-first execution order:
///
/// - Point-first order is observable: a point registered later sees an earlier point's product
///   inside collect.
/// - A finisher product can be retrieved through the registered [NekoExtensionHandle] and through
///   the result container (`NekoPluginRuntime.extensionProduct`).
/// - Two consecutive bootstraps (a full reload) share no state and throw no NPE.
/// - Immutable staged builder instances can be safely branched without cross-contamination, fail
///   fast on invalid inputs, filter by plugin subtype, and support direct `isEnabled`/`collect`
///   execution with [Sealable#seal()] invoked after `finisher`.
class NekoPluginExtensionPointTest {

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    /// A later point reads an earlier point's product in collect: the second point records what it sees.
    private static final class SequencingProvider implements NekoExtensionProvider {
        NekoExtensionHandle<List<String>> firstHandle;

        @Override
        public void registerPluginExtensionPoints(NekoExtensionRegistry registry) {
            NekoExtensionPoint<List<String>> first =
                    NekoExtensionPoint.builder("test:first")
                            .initializer(context -> new ArrayList<String>())
                            .collector((plugin, acc) -> acc.add("first:" + plugin.getClass().getSimpleName()))
                            .finisher(List::copyOf)
                            .build();
            firstHandle = registry.register(first);
            registry.register(NekoExtensionPoint.builder("test:second")
                    .initializer(SecondAccumulator::new)
                    .collector((plugin, acc) -> acc.record("second:" + plugin.getClass().getSimpleName()
                            + ":firstProduct=" + acc.context().result("test:first", List.class)))
                    .finisher(acc -> List.copyOf(acc.records))
                    .build());
        }
    }

    /// Accumulator of the second point: holds the bootstrap context and queries earlier products in collect.
    private static final class SecondAccumulator {
        private final NekoExtensionContext context;
        private final List<String> records = new ArrayList<>();

        SecondAccumulator(NekoExtensionContext context) {
            this.context = context;
        }

        NekoExtensionContext context() {
            return context;
        }

        void record(String entry) {
            records.add(entry);
        }
    }

    /** Plain plugin, collected like any other: a custom point also collects plugins that do not define it. */
    private static final class PlainPluginA implements NekoJSPlugin {
    }

    private static final class PlainPluginB implements NekoJSPlugin {
    }

    @Test
    void laterPointSeesEarlierPointProductInsideCollect() {
        SequencingProvider provider = new SequencingProvider();

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(provider, new PlainPluginA(), new PlainPluginB()),
                new ScriptPropertyRegistry.Impl());

        // Point-first order: the first point finishes collecting all three plugins before the
        // second point starts; every second-point collect sees the complete first product
        assertEquals(List.of(
                "second:SequencingProvider:firstProduct=[first:SequencingProvider, first:PlainPluginA, first:PlainPluginB]",
                "second:PlainPluginA:firstProduct=[first:SequencingProvider, first:PlainPluginA, first:PlainPluginB]",
                "second:PlainPluginB:firstProduct=[first:SequencingProvider, first:PlainPluginA, first:PlainPluginB]"),
                runtime.extensionProduct("test:second", List.class),
                "collector of the later point must observe the finished product of the earlier point");
    }

    @Test
    void finisherProductRetrievableViaHandleAndResultContainer() {
        SequencingProvider provider = new SequencingProvider();

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(provider, new PlainPluginA()), new ScriptPropertyRegistry.Impl());

        List<String> expected = List.of("first:SequencingProvider", "first:PlainPluginA");

        assertTrue(provider.firstHandle.isFinished(), "handle must be finished after bootstrap completes");
        assertEquals(expected, provider.firstHandle.result(),
                "handle must expose the finisher product of its extension point");
        assertEquals("test:first", provider.firstHandle.pointId());
        assertEquals(expected, runtime.extensionProduct("test:first", List.class),
                "result container must expose the same product");
        assertTrue(runtime.extensionProducts().containsKey("test:second"),
                "custom point products must appear in the runtime result container");
        assertNull(runtime.extensionProduct("test:missing", List.class),
                "unknown point id yields null instead of throwing");

        assertThrows(IllegalStateException.class,
                () -> runtime.extensionProduct("test:first", String.class),
                "product type mismatch must fail fast");
    }

    /** Two consecutive bootstraps (a full reload): no leaked state, no NPE. */
    private static final class NodeModulePlugin implements NekoJSPlugin, NodeModulesPoint.Contributor {
        @Override
        public void registerNodeModules(NodeModuleRegister registry) {
            registry.register("test:round", "module.exports = 'round'");
        }
    }

    @Test
    void consecutiveBootstrapsDoNotLeakStateOrCrash() {
        NekoPluginRuntime first = NekoPluginBootstrap.bootstrap(
                List.of(new NodeModulePlugin()), new ScriptPropertyRegistry.Impl());
        assertEquals("module.exports = 'round'", first.nodeModules().get("test:round"),
                "first round must see the plugin-registered module");

        // The second round clears no static singleton by reflection: the probe finisher's setInstance
        // must replace the old one
        NekoPluginRuntime second = assertDoesNotThrow(
                () -> NekoPluginBootstrap.bootstrap(List.of(), new ScriptPropertyRegistry.Impl()),
                "second bootstrap (simulated full reload) must not crash on static singletons");

        assertFalse(second.nodeModules().containsKey("test:round"),
                "accumulators are rebuilt per bootstrap: first round registrations must not leak");
        assertTrue(ProbeBackendRegistry.get().isLocked(),
                "probe singleton must be replaced (not duplicated) by the second bootstrap");

        // The second round registers the same module id again: the new accumulator accepts writes and
        // the product is delivered
        NekoPluginRuntime third = NekoPluginBootstrap.bootstrap(
                List.of(new NodeModulePlugin()), new ScriptPropertyRegistry.Impl());
        assertEquals("module.exports = 'round'", third.nodeModules().get("test:round"));
    }

    /**
     * Built-in points use the same shape: the finisher product goes straight into the result
     * container (the probe point is one example).
     */
    @Test
    void builtInPointsRunAsSelfContainedPoints() {
        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(), new ScriptPropertyRegistry.Impl());

        assertSame(ProbeBackendRegistry.get(),
                runtime.extensionProduct("nekojs:probe_backends", ProbeBackendRegistry.class),
                "probe_backends finisher must publish the locked registry as its product");
        assertTrue(runtime.extensionProducts().keySet().containsAll(List.of(
                "nekojs:script_compilers", "nekojs:script_properties", "nekojs:bindings",
                "nekojs:adapters", "nekojs:type_docs", "nekojs:node_type_docs", "nekojs:node_modules",
                "nekojs:events", "nekojs:recipe_namespaces", "nekojs:recipe_schemas",
                "nekojs:recipe_lifecycle", "nekojs:lifecycle", "nekojs:probe_backends")),
                "all built-in points must publish products into the result container");
    }

    /**
     * registerEvents and registerClientEvents register groups with the same name: a server process
     * has only the server bus.
     */
    private static final class MixedEventsPlugin implements NekoJSPlugin, EventsPoint.Contributor, ClientEventsPoint.Contributor {
        @Override
        public void registerEvents(EventGroupRegistry registry) {
            EventGroup group = EventGroup.of("SharedEvents");
            group.add("serverBus", ScriptType.SERVER, EventBusJS.of(Object.class));
            registry.register(group);
        }

        @Override
        public void registerClientEvents(EventGroupRegistry registry) {
            EventGroup group = EventGroup.of("SharedEvents");
            group.add("clientBus", ScriptType.CLIENT, EventBusJS.of(Object.class));
            registry.register(group);
        }
    }

    /**
     * client_events (collected on the client only) reads the {@code nekojs:events} product in its
     * initializer: on a client process the two same-named groups merge and the product freezes; on
     * a dedicated server the whole point is skipped and its product falls back to the events
     * product.
     */
    @Test
    void clientEventsPointMergesEarlierEventsProductOnClientOnly() throws Exception {
        // The default test platform has isClient=false: client_events is skipped and the group has only the server bus
        NekoPluginRuntime serverRuntime = NekoPluginBootstrap.bootstrap(
                List.of(new MixedEventsPlugin()), new ScriptPropertyRegistry.Impl());
        assertEquals(Set.of("serverBus"),
                serverRuntime.eventGroups().values().stream().filter(group -> group.name().equals("SharedEvents")).findFirst().orElseThrow().viewBuses().keySet(),
                "on a dedicated server the client_events point must be skipped entirely");

        // Switch the platform to the client: the client_events initializer reads the events product and
        // merges same-named groups
        Field instance = Platform.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        Object original = instance.get(null);
        Path gameDir = Path.of(System.getProperty("java.io.tmpdir"), "nekojs-test-gamedir");
        IPlatform clientPlatform = (IPlatform) Proxy.newProxyInstance(
                IPlatform.class.getClassLoader(),
                new Class<?>[]{IPlatform.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("isClient")) {
                        return Boolean.TRUE;
                    }
                    return method.invoke(new TestPlatformInit.TestIPlatform(gameDir), args);
                });
        try {
            instance.set(null, clientPlatform);
            NekoPluginRuntime clientRuntime = NekoPluginBootstrap.bootstrap(
                    List.of(new MixedEventsPlugin()), new ScriptPropertyRegistry.Impl());

            EventGroup merged = clientRuntime.eventGroups().values().stream().filter(group -> group.name().equals("SharedEvents")).findFirst().orElseThrow();
            assertNotNull(merged, "client bootstrap must expose the merged group");
            assertEquals(Set.of("serverBus", "clientBus"), merged.viewBuses().keySet(),
                    "client_events must merge its buses into the earlier events product's group");
            assertThrows(IllegalStateException.class,
                    () -> merged.add("lateBus", ScriptType.SERVER, EventBusJS.of(Object.class)),
                    "merged event groups must be frozen by the client_events finisher");
        } finally {
            instance.set(null, original);
        }
    }

    /**
     * Unowned plugin declaring both versioned and stable event publications and registering the
     * same global binding across multiple ScriptType registries.
     */
    private static final class UnownedModuleSurfacePlugin
            implements NekoJSPlugin, EventsPoint.Contributor, BindingsPoint.Contributor {
        @Override
        public void registerEvents(EventGroupRegistry registry) {
            EventGroup group = EventGroup.of("AddonEvents");
            group.server("ready", Object.class, api -> {
                api.versioned();
                api.stable();
            });
            registry.register(group);
        }

        @Override
        public void registerBinding(BindingRegistry registry) {
            if (registry.scriptType() == ScriptType.STARTUP || registry.scriptType() == ScriptType.SERVER) {
                registry.register("SharedHelper", "helper-instance");
            }
        }
    }

    private static final class SecondSameGroupPlugin implements NekoJSPlugin, EventsPoint.Contributor {
        @Override
        public void registerEvents(EventGroupRegistry registry) {
            EventGroup group = EventGroup.of("AddonEvents");
            group.server("reloaded", Object.class, api -> api.versioned());
            registry.register(group);
        }
    }

    @Test
    void unownedBootstrapNormalizesModuleEventOwnerAndDeduplicatesLegacyReservations() {
        UnownedModuleSurfacePlugin plugin = new UnownedModuleSurfacePlugin();

        NekoPluginRuntime runtime = assertDoesNotThrow(
                () -> NekoPluginBootstrap.bootstrap(List.of(plugin), new ScriptPropertyRegistry.Impl()),
                "unowned bootstrap must normalize class-name owner IDs without throwing NEKO-4057");

        String expectedOwner = PluginOwnerIds.resolve(null, plugin);
        assertTrue(expectedOwner.matches("[a-z0-9_.-]+"),
                "resolved owner must satisfy module owner pattern");

        List<ModuleEventGroup> moduleGroups = runtime.moduleEventGroups();
        Set<String> moduleIds = moduleGroups.stream()
                .map(ModuleEventGroup::moduleId)
                .collect(Collectors.toSet());
        assertEquals(
                Set.of("nekojs:event/versioned/" + expectedOwner, "nekojs:event/stable/" + expectedOwner),
                moduleIds,
                "moduleEventGroups must expose lowercase versioned and stable module IDs");
        for (String moduleId : moduleIds) {
            assertEquals(moduleId.toLowerCase(Locale.ROOT), moduleId,
                    "moduleId must be lowercase: " + moduleId);
        }

        // Verify that SharedHelper was registered in both STARTUP and SERVER, yet buildLegacyReservations
        // emits each global reservation name at most once (including across distinct event group owners).
        assertTrue(runtime.bindings(ScriptType.STARTUP).containsKey("SharedHelper"));
        assertTrue(runtime.bindings(ScriptType.SERVER).containsKey("SharedHelper"));

        NekoPluginRuntime multiOwnerRuntime = NekoPluginBootstrap.bootstrap(
                List.of(plugin, new SecondSameGroupPlugin()), new ScriptPropertyRegistry.Impl());
        List<LegacyGlobalReservation> reservations =
                NekoPluginBootstrap.buildLegacyReservations(multiOwnerRuntime.extensionProducts());
        List<String> names = reservations.stream()
                .map(LegacyGlobalReservation::globalName)
                .toList();
        assertEquals(new LinkedHashSet<>(names).size(), names.size(),
                "LegacyGlobalReservation list must not contain duplicate global names: " + names);
        assertEquals(1L, names.stream().filter("SharedHelper"::equals).count(),
                "SharedHelper registered across multiple ScriptTypes must be reserved once");
        assertEquals(1L, names.stream().filter("AddonEvents"::equals).count(),
                "AddonEvents registered across multiple owners must be reserved once");
    }

    @Test
    void pluginOwnerIdsResolvesValidCoreBlankAndLegacyInputs() {
        PlainPluginA sample = new PlainPluginA();
        NekoBuiltinPointsPlugin builtinPoints =
                new NekoBuiltinPointsPlugin(new ScriptPropertyRegistry.Impl(), false);

        assertEquals("my-addon_1.0", PluginOwnerIds.resolve("my-addon_1.0", sample));
        assertEquals("nekojs", PluginOwnerIds.resolve(null, null));
        assertEquals("nekojs", PluginOwnerIds.resolve("   ", null));
        assertEquals("nekojs", PluginOwnerIds.resolve(null, builtinPoints));
        assertEquals("legacy.com.example.myplugin.inner",
                PluginOwnerIds.resolve("legacy:com.example.MyPlugin$Inner", sample));
        assertEquals("nekojs", PluginOwnerIds.resolve(":::$$$---...", sample));
    }

    private interface TaggedPlugin extends NekoJSPlugin {
        String tag();
    }

    private static final class TaggedPluginA implements TaggedPlugin {
        @Override
        public String tag() {
            return "alpha";
        }
    }

    private static final class RecordingSealable implements Sealable {
        final List<String> items = new ArrayList<>();
        boolean sealedDuringFinisher;
        boolean sealed;

        void add(String value) {
            if (sealed) {
                throw new IllegalStateException("accumulator is sealed");
            }
            items.add(value);
        }

        @Override
        public void seal() {
            sealed = true;
        }
    }

    private static NekoExtensionContext stubContext(boolean client) {
        return new NekoExtensionContext() {
            @Override
            public boolean client() {
                return client;
            }

            @Override
            public <R> R result(NekoExtensionPoint<R> point) {
                return null;
            }

            @Override
            public <R> R result(String pointId, Class<R> type) {
                return null;
            }

            @Override
            public <R> R resultOrThrow(NekoExtensionPoint<R> point) {
                throw new IllegalStateException("missing " + point.id());
            }

            @Override
            public <R> R resultOrThrow(String pointId, Class<R> type) {
                throw new IllegalStateException("missing " + pointId);
            }
        };
    }

    @Test
    void stagedBuilderBranchesAreImmutableAndIsolated() {
        NekoExtensionPoint.Builder<NekoJSPlugin> baseBuilder = NekoExtensionPoint.builder("test:branch")
                .dependsOn("dep:shared");

        NekoExtensionPoint<List<String>> branchA = baseBuilder
                .dependsOn("dep:a")
                .dependsOnOptional("opt:a")
                .clientOnly()
                .initializer(ctx -> new ArrayList<String>())
                .collector((plugin, acc) -> acc.add("a:" + plugin.getClass().getSimpleName()))
                .finisher(List::copyOf)
                .build();

        NekoExtensionPoint<Integer> branchB = baseBuilder
                .dependsOn("dep:b")
                .dependsOnOptional("opt:b")
                .initializer(ctx -> new StringBuilder())
                .collector((plugin, acc) -> acc.append(plugin.getClass().getSimpleName()))
                .finisher(StringBuilder::length)
                .build();

        assertEquals(Set.of("dep:shared", "dep:a"), branchA.dependencies());
        assertEquals(Set.of("opt:a"), branchA.optionalDependencies());
        assertFalse(branchA.isEnabled(stubContext(false)));
        assertTrue(branchA.isEnabled(stubContext(true)));

        assertEquals(Set.of("dep:shared", "dep:b"), branchB.dependencies());
        assertEquals(Set.of("opt:b"), branchB.optionalDependencies());
        assertTrue(branchB.isEnabled(stubContext(false)));

        NekoExtensionPoint.CollectorStage<NekoJSPlugin, List<String>> collectorStage = baseBuilder
                .initializer(ctx -> new ArrayList<>());
        NekoExtensionPoint<List<String>> fromCollectorA = collectorStage
                .collector((plugin, acc) -> acc.add("c1"))
                .finisher(List::copyOf)
                .build();
        NekoExtensionPoint<List<String>> fromCollectorB = collectorStage
                .collector((plugin, acc) -> acc.add("c2"))
                .finisher(List::copyOf)
                .build();

        NekoExtensionPoint.FinisherStage<List<String>> finisherStage = collectorStage
                .collector((plugin, acc) -> acc.add(plugin.getClass().getSimpleName()));
        NekoExtensionPoint<List<String>> asList = finisherStage.finisher(List::copyOf).build();
        NekoExtensionPoint<Integer> asCount = finisherStage.finisher(List::size).build();

        NekoExtensionContext ctx = stubContext(true);
        List<NekoJSPlugin> plugins = List.of(new PlainPluginA(), new PlainPluginB());

        assertEquals(List.of("a:PlainPluginA", "a:PlainPluginB"), branchA.collect(plugins, ctx));
        assertEquals("PlainPluginAPlainPluginB".length(), branchB.collect(plugins, ctx));
        assertEquals(List.of("c1", "c1"), fromCollectorA.collect(plugins, ctx));
        assertEquals(List.of("c2", "c2"), fromCollectorB.collect(plugins, ctx));
        assertEquals(List.of("PlainPluginA", "PlainPluginB"), asList.collect(plugins, ctx));
        assertEquals(2, asCount.collect(plugins, ctx));
    }

    @Test
    void stagedBuilderFailsFastOnNullOrBlankArguments() {
        assertThrows(IllegalArgumentException.class, () -> NekoExtensionPoint.builder(null));
        assertThrows(IllegalArgumentException.class, () -> NekoExtensionPoint.builder("   "));
        assertThrows(IllegalArgumentException.class, () -> NekoExtensionPoint.builder("", NekoJSPlugin.class));
        assertThrows(NullPointerException.class, () -> NekoExtensionPoint.builder("test:id", null));

        NekoExtensionPoint.Builder<NekoJSPlugin> builder = NekoExtensionPoint.builder("test:valid");
        assertThrows(NullPointerException.class, () -> builder.enabledWhen(null));
        assertThrows(NullPointerException.class, () -> builder.dependsOn((NekoExtensionPoint<?>[]) null));
        assertThrows(NullPointerException.class, () -> builder.dependsOn(new NekoExtensionPoint<?>[]{null}));
        assertThrows(NullPointerException.class, () -> builder.dependsOn((String[]) null));
        assertThrows(IllegalArgumentException.class, () -> builder.dependsOn((String) null));
        assertThrows(IllegalArgumentException.class, () -> builder.dependsOn("  "));
        assertThrows(NullPointerException.class, () -> builder.dependsOnOptional((NekoExtensionPoint<?>[]) null));
        assertThrows(NullPointerException.class, () -> builder.dependsOnOptional(new NekoExtensionPoint<?>[]{null}));
        assertThrows(NullPointerException.class, () -> builder.dependsOnOptional((String[]) null));
        assertThrows(IllegalArgumentException.class, () -> builder.dependsOnOptional((String) null));
        assertThrows(IllegalArgumentException.class, () -> builder.dependsOnOptional(""));
        assertThrows(NullPointerException.class, () -> builder.initializer(null));

        NekoExtensionPoint.CollectorStage<NekoJSPlugin, List<String>> collectorStage =
                builder.initializer(ctx -> new ArrayList<>());
        assertThrows(NullPointerException.class, () -> collectorStage.collector(null));

        NekoExtensionPoint.FinisherStage<List<String>> finisherStage =
                collectorStage.collector((plugin, acc) -> { });
        assertThrows(NullPointerException.class, () -> finisherStage.finisher(null));

        NekoExtensionPoint<List<String>> point = finisherStage.finisher(List::copyOf).build();
        assertThrows(NullPointerException.class, () -> point.isEnabled(null));
        assertThrows(NullPointerException.class, () -> point.collect(null, stubContext(false)));
        assertThrows(NullPointerException.class, () -> point.collect(List.of(), null));
    }

    @Test
    void twoArgBuilderFiltersPluginsBySubtypeInBootstrapAndDirectCollect() {
        NekoExtensionPoint<List<String>> point = NekoExtensionPoint.builder("test:tagged", TaggedPlugin.class)
                .initializer(ctx -> new ArrayList<String>())
                .collector((plugin, acc) -> acc.add(plugin.tag()))
                .finisher(List::copyOf)
                .build();

        assertEquals(List.of("alpha"),
                point.collect(List.of(new PlainPluginA(), new TaggedPluginA(), new PlainPluginB()), stubContext(false)));

        NekoExtensionProvider provider = registry -> registry.register(point);
        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(provider, new PlainPluginA(), new TaggedPluginA()),
                new ScriptPropertyRegistry.Impl());
        assertEquals(List.of("alpha"), runtime.extensionProduct("test:tagged", List.class));
    }

    @Test
    void directCollectEvaluatesEnabledAndSealsAccumulatorAfterFinisher() {
        List<RecordingSealable> captured = new ArrayList<>();
        NekoExtensionPoint<List<String>> point = NekoExtensionPoint.builder("test:sealable", TaggedPlugin.class)
                .clientOnly()
                .initializer(ctx -> {
                    RecordingSealable acc = new RecordingSealable();
                    captured.add(acc);
                    return acc;
                })
                .collector((plugin, acc) -> acc.add(plugin.tag()))
                .finisher(acc -> {
                    acc.sealedDuringFinisher = acc.sealed;
                    return List.copyOf(acc.items);
                })
                .build();

        assertEquals("NekoExtensionPoint[test:sealable]", point.toString());
        assertFalse(point.isEnabled(stubContext(false)));
        assertTrue(point.isEnabled(stubContext(true)));

        List<String> product = point.collect(List.of(new TaggedPluginA(), new PlainPluginA()), stubContext(true));
        assertEquals(List.of("alpha"), product);
        assertEquals(1, captured.size());
        RecordingSealable acc = captured.get(0);
        assertFalse(acc.sealedDuringFinisher, "seal() must run after finisher returns");
        assertTrue(acc.sealed, "Sealable accumulator must be sealed once collect finishes");
        assertThrows(IllegalStateException.class, () -> acc.add("late"));
    }

    @Test
    void contextResultMethodsFailFastOnNullTypeEvenWhenPointIsMissing() {
        NekoExtensionProvider provider = registry -> registry.register(
                NekoExtensionPoint.builder("test:null-type-check")
                        .initializer(ctx -> {
                            assertThrows(NullPointerException.class,
                                    () -> ctx.result("test:missing", null),
                                    "result(id, null) must fail fast with NPE even when point is missing");
                            assertThrows(NullPointerException.class,
                                    () -> ctx.resultOrThrow("test:missing", null),
                                    "resultOrThrow(id, null) must fail fast with NPE even when point is missing");
                            assertThrows(NullPointerException.class,
                                    () -> ctx.result((NekoExtensionPoint<?>) null),
                                    "result((NekoExtensionPoint) null) must fail fast with NPE");
                            assertThrows(NullPointerException.class,
                                    () -> ctx.resultOrThrow((NekoExtensionPoint<?>) null),
                                    "resultOrThrow((NekoExtensionPoint) null) must fail fast with NPE");
                            return "checked";
                        })
                        .collector((plugin, acc) -> { })
                        .finisher(acc -> acc)
                        .build());

        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(provider), new ScriptPropertyRegistry.Impl());
        assertEquals("checked", runtime.extensionProduct("test:null-type-check", String.class));
    }

    @Test
    void collectAcceptsNullOwnerLabelsWithoutNpe() {
        NekoExtensionProvider customProvider = registry -> registry.register(
                NekoExtensionPoint.builder("test:null-owner-labels")
                        .initializer(ctx -> new ArrayList<String>())
                        .collector((plugin, acc) -> acc.add(plugin.getClass().getSimpleName()))
                        .finisher(List::copyOf)
                        .build());

        var products = assertDoesNotThrow(
                () -> NekoPluginBootstrap.collect(
                        List.of(new UnownedModuleSurfacePlugin(), customProvider),
                        null,
                        new ScriptPropertyRegistry.Impl()),
                "collect must accept null ownerLabels without throwing NullPointerException");
        assertTrue(products.containsKey("test:null-owner-labels"),
                "custom point product must be collected when ownerLabels is null");
    }
}
