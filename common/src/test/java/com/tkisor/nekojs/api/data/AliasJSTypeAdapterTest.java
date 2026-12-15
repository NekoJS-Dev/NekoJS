package com.tkisor.nekojs.api.data;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.core.plugin.NekoPluginBootstrap;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static com.tkisor.nekojs.api.AdapterInputShape.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link AliasJSTypeAdapter}: lazy source resolution, pass-through of the probe side, priority and
 * cycle detection.
 *
 * <p>Every source adapter is a synthetic lambda that does not inspect the Value, so the tests need
 * no real Graal conversion; plain values from {@code Value.asValue} are enough.
 */
class AliasJSTypeAdapterTest {

    /** Source type fixture. */
    static class Src {}

    /** Target type fixture. */
    static class Dst {}

    private static JSTypeAdapter<Src> srcAdapter() {
        return new JSTypeAdapter<>() {
            @Override
            public Class<Src> getTargetClass() {
                return Src.class;
            }

            @Override
            public boolean test(Value value) {
                return value.isString();
            }

            @Override
            public Src apply(Value value) {
                return new Src();
            }

            @Override
            public ConversionPrecedence getPrecedence() {
                return ConversionPrecedence.HIGH;
            }

            @Override
            public List<AdapterInputShape> inputShapes() {
                return List.of(self(), string());
            }

            @Override
            public Optional<String> syntaxDoc() {
                return Optional.of("src syntax");
            }
        };
    }

    private static JSTypeAdapterRegistry registryWith(JSTypeAdapter<?>... adapters) {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        for (JSTypeAdapter<?> adapter : adapters) registry.register(adapter);
        return registry;
    }

    @Test
    void applyConvertsViaSourceThenConverter() {
        JSTypeAdapterRegistry registry = registryWith(srcAdapter());
        AliasJSTypeAdapter<Src, Dst> alias = new AliasJSTypeAdapter<>(
                Dst.class, Src.class, src -> new Dst(), null, registry);
        registry.register(alias);

        assertTrue(alias.test(Value.asValue("hit")));
        assertFalse(alias.test(Value.asValue(42)));
        assertInstanceOf(Dst.class, alias.apply(Value.asValue("hit")));
    }

    @Test
    void precedenceAndProbeSurfacePassThroughToSource() {
        JSTypeAdapterRegistry registry = registryWith(srcAdapter());
        AliasJSTypeAdapter<Src, Dst> alias = new AliasJSTypeAdapter<>(
                Dst.class, Src.class, src -> new Dst(), null, registry);
        registry.register(alias);

        assertEquals(ConversionPrecedence.HIGH, alias.getPrecedence());
        assertEquals(srcAdapter().inputShapes(), alias.inputShapes());
        assertEquals(Optional.of("src syntax"), alias.syntaxDoc());
    }

    @Test
    void explicitPrecedenceOverridesSource() {
        JSTypeAdapterRegistry registry = registryWith(srcAdapter());
        AliasJSTypeAdapter<Src, Dst> alias = new AliasJSTypeAdapter<>(
                Dst.class, Src.class, src -> new Dst(), ConversionPrecedence.LOWEST, registry);
        registry.register(alias);

        assertEquals(ConversionPrecedence.LOWEST, alias.getPrecedence());
    }

    @Test
    void unresolvableSourceFallsBackRatherThanThrowing() {
        // Empty registry with an unregistered alias: the probe and the priority read fall back to defaults,
        // test accepts nothing, and apply reports a configuration error
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        AliasJSTypeAdapter<Src, Dst> alias = new AliasJSTypeAdapter<>(
                Dst.class, Src.class, src -> new Dst(), null, registry);
        registry.register(alias);

        assertEquals(ConversionPrecedence.LOWEST, alias.getPrecedence());
        assertEquals(List.of(), alias.inputShapes());
        assertFalse(alias.test(Value.asValue("hit")));
        assertThrows(IllegalStateException.class, () -> alias.apply(Value.asValue("hit")));
    }

    @Test
    void aliasCanBeRegisteredBeforeItsSource() {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        AliasJSTypeAdapter<Src, Dst> alias = new AliasJSTypeAdapter<>(
                Dst.class, Src.class, src -> new Dst(), null, registry);
        registry.register(alias);
        registry.register(srcAdapter());

        assertTrue(alias.test(Value.asValue("hit")));
        assertInstanceOf(Dst.class, alias.apply(Value.asValue("hit")));
        assertEquals(ConversionPrecedence.HIGH, alias.getPrecedence());
    }

    @Test
    void aliasChainResolvesToTerminalAdapter() {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        // Chain: Dst aliases from Mid, Mid aliases from Src, and Src is the real adapter at the end
        class Mid {}
        JSTypeAdapter<Src> source = srcAdapter();
        AliasJSTypeAdapter<Src, Mid> midAlias = new AliasJSTypeAdapter<>(
                Mid.class, Src.class, src -> new Mid(), null, registry);
        AliasJSTypeAdapter<Mid, Dst> topAlias = new AliasJSTypeAdapter<>(
                Dst.class, Mid.class, mid -> new Dst(), null, registry);
        registry.register(topAlias);
        registry.register(midAlias);
        registry.register(source);

        assertTrue(topAlias.test(Value.asValue("hit")));
        assertInstanceOf(Dst.class, topAlias.apply(Value.asValue("hit")));
        // The probe side is passed through from the end of the chain
        assertEquals(srcAdapter().inputShapes(), topAlias.inputShapes());
    }

    @Test
    void aliasCycleIsRejectedOnUse() {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        AliasJSTypeAdapter<Src, Dst> a = new AliasJSTypeAdapter<>(
                Dst.class, Src.class, src -> new Dst(), null, registry);
        AliasJSTypeAdapter<Dst, Src> b = new AliasJSTypeAdapter<>(
                Src.class, Dst.class, dst -> new Src(), null, registry);
        registry.register(a);
        registry.register(b);

        assertFalse(a.test(Value.asValue("hit")));
        assertThrows(IllegalStateException.class, () -> a.apply(Value.asValue("hit")));
    }

    @Test
    void selfAliasIsRejectedAtRegistration() {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        assertThrows(IllegalArgumentException.class,
                () -> registry.registerAlias(Dst.class, Dst.class, dst -> dst));
    }

    @Test
    void registryEntryPointRegistersAndDelegates() {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        registry.register(srcAdapter());
        registry.registerAlias(Dst.class, Src.class, src -> new Dst());

        JSTypeAdapter<?> alias = registry.view().stream()
                .filter(a -> a.getTargetClass() == Dst.class)
                .findFirst().orElseThrow();
        assertInstanceOf(Dst.class, alias.apply(Value.asValue("hit")));
    }

    @Test
    void viewsAreDetachedDuringRegistrationAndSharedAfterFreeze() {
        var registry = new JSTypeAdapterRegistry.Impl();
        registry.registerAlias(Dst.class, Src.class, src -> new Dst());
        var before = registry.view();
        registry.register(srcAdapter());
        registry.freeze();

        assertEquals(1, before.size());
        assertEquals(2, registry.view().size());
        assertSame(registry.view(), registry.view());
        assertThrows(UnsupportedOperationException.class, before::clear);
        assertThrows(UnsupportedOperationException.class, registry.view()::clear);
        assertThrows(IllegalStateException.class, () -> registry.register((JsTypeAdapter<Src>) null));
    }

    @Test
    void freezeRejectsLateRegistrationAndValidatesAliasGraph() {
        JSTypeAdapterRegistry.Impl valid = new JSTypeAdapterRegistry.Impl();
        valid.register(srcAdapter());
        valid.registerAlias(Dst.class, Src.class, src -> new Dst());
        valid.freeze();

        assertThrows(IllegalStateException.class, () -> valid.register(srcAdapter()),
                "registering an adapter after freeze must fail fast");

        JSTypeAdapterRegistry.Impl missingSource = new JSTypeAdapterRegistry.Impl();
        missingSource.registerAlias(Dst.class, Src.class, src -> new Dst());
        IllegalStateException missingError = assertThrows(IllegalStateException.class, missingSource::freeze,
                "freeze must fail fast when an alias source is missing");
        assertTrue(missingError.getMessage().contains(Src.class.getName()), missingError.getMessage());
        assertThrows(IllegalStateException.class, () -> missingSource.register(srcAdapter()));
        assertThrows(UnsupportedOperationException.class, missingSource.view()::clear);

        class Third {}
        JSTypeAdapterRegistry.Impl cyclic = new JSTypeAdapterRegistry.Impl();
        cyclic.registerAlias(Dst.class, Src.class, src -> new Dst());
        cyclic.registerAlias(Src.class, Third.class, t -> new Src());
        cyclic.registerAlias(Third.class, Dst.class, dst -> new Third());
        IllegalStateException cycleError = assertThrows(IllegalStateException.class, cyclic::freeze,
                "freeze must fail fast on cyclic alias chains");
        assertTrue(cycleError.getMessage().contains("cycle"), cycleError.getMessage());
    }

    @Test
    void adaptersPointFreezesAndRejectsCyclicAliasesDuringBootstrap() {
        TestPlatformInit.ensureInitialized();
        NekoJSPlugin cyclicPlugin = new NekoJSPlugin() {
            @Override
            public void registerAdapters(JSTypeAdapterRegistry registry) {
                registry.registerAlias(Dst.class, Src.class, src -> new Dst());
                registry.registerAlias(Src.class, Dst.class, dst -> new Src());
            }
        };

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> NekoPluginBootstrap.bootstrap(List.of(cyclicPlugin), new ScriptPropertyRegistry.Impl()),
                "AdaptersPoint finisher must freeze the registry and reject cyclic aliases");
        assertTrue(error.getMessage().contains("cycle"), error.getMessage());
    }

    @Test
    void unfrozenCyclicAliasMetadataQueriesDoNotStackOverflow() {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        AliasJSTypeAdapter<Src, Dst> a = new AliasJSTypeAdapter<>(
                Dst.class, Src.class, src -> new Dst(), null, registry);
        AliasJSTypeAdapter<Dst, Src> b = new AliasJSTypeAdapter<>(
                Src.class, Dst.class, dst -> new Src(), null, registry);
        registry.register(a);
        registry.register(b);

        assertEquals(ConversionPrecedence.LOWEST, a.getPrecedence(),
                "unfrozen cyclic alias precedence query must fall back without StackOverflowError");
        assertEquals(List.of(), a.inputShapes(),
                "unfrozen cyclic alias inputShapes query must fall back without StackOverflowError");
        assertEquals(Optional.empty(), a.syntaxDoc(),
                "unfrozen cyclic alias syntaxDoc query must fall back without StackOverflowError");
    }
}
