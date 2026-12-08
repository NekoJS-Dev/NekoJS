package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NekoExtensionPointTestAccess;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.api.plugin.NodeModuleRegister;
import com.tkisor.nekojs.api.plugin.PluginLifecycleRegister;
import com.tkisor.nekojs.api.preflight.ScriptPreflightRegistry;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleRegister;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceRegister;
import com.tkisor.nekojs.api.recipe.RecipeSchemaRegister;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Pairing rules for the two-part model: [NekoJSPlugin] projects the built-in Points, and a
/// Point file is the single source of truth. This test guards the pairing protocol mechanically. A
/// new collecting channel needs four changes together (the Point file, the default hook on the base
/// interface, one line in the built-in list, and one row in the pairing table here); missing one
/// turns the test red. That keeps the base interface from growing back into a fat interface with
/// no source of truth.
///
/// Five rules:
/// 1. The collecting point ids registered by the built-in list ([NekoBuiltinPointsPlugin]) match
///    the pairing table exactly;
/// 2. Every collecting point reports `NekoJSPlugin.class` from `pluginType()`, so it collects from
///    all plugins; overriding takes part, an empty default is a no-op, and an explicit implements
///    Contributor is equivalent to overriding the base interface;
/// 3. Every paired hook is declared on the base interface and is default (not abstract: without an
///    override, the default body takes part);
/// 4. The base interface's `register*` methods equal the paired hooks exactly; a new `register*`
///    method without a pairing turns the test red;
/// 5. Each point defines its collector in its own Point file (the lambda's runtime class carries
///    the defining class name, which catches a collector pasted into another Point file).
///
/// Direct-call hooks of the callback families (`init`, `attachXxxData`, `generateXxx`,
/// `modifyWorkspaceConfig`, `beforeRecipeLoading`, `afterRecipes`) do not start with `register`
/// and stay outside this check. The pairing table is keyed by extension point id: bindings and
/// script_properties are closure factories with no static POINT constant, so their instance
/// identity cannot serve as the key.
class PluginHookPairingTest {

    /// Pairing table with one row per collecting built-in point: extension point id, facade hook,
    /// signature (fully qualified parameter type names), and defining class. Adding a channel
    /// means adding a row here, and the signature is kept in sync with the hook declaration.
    private record Channel(String pointId, String hook, String pointClass, List<String> paramTypes) {
    }

    private static final List<Channel> CHANNELS = List.of(
            new Channel(EventsPoint.ID, "registerEvents", "EventsPoint", List.of(EventGroupRegistry.class.getName())),
            new Channel(ClientEventsPoint.ID, "registerClientEvents", "ClientEventsPoint", List.of(EventGroupRegistry.class.getName())),
            new Channel(BindingsPoint.ID, "registerBinding", "BindingsPoint", List.of(BindingRegistry.class.getName())),
            new Channel(AdaptersPoint.ID, "registerAdapters", "AdaptersPoint", List.of(JSTypeAdapterRegistry.class.getName())),
            new Channel(TypeDocsPoint.ID, "registerTypeDocs", "TypeDocsPoint", List.of(TypeDocsRegister.class.getName())),
            new Channel(NodeTypeDocsPoint.ID, "registerNodeTypeDocs", "NodeTypeDocsPoint", List.of(TypeDocsRegister.class.getName())),
            new Channel(NodeModulesPoint.ID, "registerNodeModules", "NodeModulesPoint", List.of(NodeModuleRegister.class.getName())),
            new Channel(ScriptCompilersPoint.ID, "registerScriptCompilers", "ScriptCompilersPoint", List.of(ScriptCompilerRegistrar.class.getName())),
            new Channel(ScriptPreflightsPoint.ID, "registerScriptPreflights", "ScriptPreflightsPoint", List.of(ScriptPreflightRegistry.class.getName())),
            new Channel(ScriptPropertiesPoint.ID, "registerScriptProperties", "ScriptPropertiesPoint", List.of(ScriptPropertyRegistry.class.getName())),
            new Channel(RecipeNamespacesPoint.ID, "registerRecipeNamespaces", "RecipeNamespacesPoint", List.of(RecipeNamespaceRegister.class.getName())),
            new Channel(RecipeSchemasPoint.ID, "registerRecipeSchemas", "RecipeSchemasPoint", List.of(RecipeSchemaRegister.class.getName())),
            new Channel(RecipeLifecyclePoint.ID, "registerRecipeLifecycleHooks", "RecipeLifecyclePoint", List.of(RecipeLifecycleRegister.class.getName())),
            new Channel(LifecyclePoint.ID, "registerLifecycleHooks", "LifecyclePoint", List.of(PluginLifecycleRegister.class.getName())),
            new Channel(ProbeBackendsPoint.ID, "registerProbeBackends", "ProbeBackendsPoint", List.of(ProbeBackendRegistry.class.getName())));

    @Test
    void builtinListMatchesPairingTable() {
        Set<String> ids = captureBuiltinRegistrations().stream()
                .map(NekoExtensionPoint::id)
                .collect(Collectors.toSet());
        assertEquals(CHANNELS.stream().map(Channel::pointId).collect(Collectors.toSet()), ids,
                "Built-in manifest registrations must match the pairing table exactly");
    }

    @Test
    void everyCollectedPointTargetsEveryPlugin() {
        for (NekoExtensionPoint<?> point : captureBuiltinRegistrations()) {
            assertTrue(CHANNELS.stream().anyMatch(c -> c.pointId().equals(point.id())),
                    "Unlisted built-in point in pairing table: " + point.id());
            assertSame(NekoJSPlugin.class, NekoExtensionPointTestAccess.pluginType(point),
                    point.id() + " must target NekoJSPlugin.class so every plugin participates");
        }
    }

    @Test
    void facadeHooksExistOnBaseInterfaceAsDefaults() {
        for (Channel channel : CHANNELS) {
            Method hook = declaredHook(channel.hook());
            assertFalse(Modifier.isAbstract(hook.getModifiers()),
                    channel.hook() + " must be a default method so non-overriding plugins participate as a no-op");
        }
    }

    @Test
    void facadeHookSignaturesAreFrozen() {
        Map<String, List<String>> expected = CHANNELS.stream().collect(Collectors.toMap(
                Channel::hook, Channel::paramTypes, (a, b) -> a));
        expected.forEach((hookName, expectedParams) -> {
            List<String> actualParams = Arrays.stream(declaredHook(hookName).getParameterTypes())
                    .map(Class::getName)
                    .toList();
            assertEquals(expectedParams, actualParams,
                    "Author-facing signature drifted (" + hookName + "): update this frozen table after review");
        });
    }

    @Test
    void baseInterfaceExposesNoCorePackageTypes() {
        for (Method method : NekoJSPlugin.class.getDeclaredMethods()) {
            String returnType = method.getReturnType().getName();
            assertFalse(returnType.startsWith("com.tkisor.nekojs.core."),
                    "NekoJSPlugin." + method.getName() + " must not expose core return type: " + returnType);
            for (Class<?> paramType : method.getParameterTypes()) {
                String paramName = paramType.getName();
                assertFalse(paramName.startsWith("com.tkisor.nekojs.core."),
                        "NekoJSPlugin." + method.getName() + " must not expose core parameter type: " + paramName);
            }
        }
    }

    @Test
    void baseInterfaceHasNoUnpairedRegisterHooks() {
        Set<String> registerHooks = declaredMethodNames().stream()
                .filter(name -> name.startsWith("register"))
                .collect(Collectors.toSet());
        Set<String> expected = new HashSet<>(CHANNELS.stream().map(Channel::hook).toList());
        assertEquals(expected, registerHooks,
                "Base interface declares a register* method without a paired Point");
    }

    /// A collector must be defined in its own Point file. A lambda or method reference carries the
    /// defining class FQCN in its runtime class name (on HotSpot it looks like
    /// `<defining class>$$Lambda/0x...`, the stable hidden class form since JDK 9), so stripping
    /// the `$Lambda` suffix gives the defining class. A collector pasted across files (such as
    /// `EventsPoint`'s collector pasted into `ClientEventsPoint`) lands in another defining class
    /// and fails the check.
    @Test
    void collectorsAreDeclaredInTheirOwnPointFiles() {
        Map<String, NekoExtensionPoint<?>> byId = captureBuiltinRegistrations().stream()
                .collect(Collectors.toMap(NekoExtensionPoint::id, Function.identity()));
        for (Channel channel : CHANNELS) {
            NekoExtensionPoint<?> point = byId.get(channel.pointId());
            String lambdaClass = NekoExtensionPointTestAccess.collector(point).getClass().getName();
            assertTrue(lambdaClass.contains("$Lambda"),
                    channel.pointId() + " collector must be a lambda or method reference, got: " + lambdaClass);
            String enclosing = lambdaClass.substring(0, lambdaClass.indexOf("$Lambda"));
            enclosing = enclosing.replaceAll("\\$+$", "");
            assertTrue(enclosing.endsWith("." + channel.pointClass()),
                    channel.pointId() + " collector must be declared in " + channel.pointClass()
                            + ", actual defining class: " + enclosing);
        }
    }

    /// Captures every built-in point registered by the [NekoBuiltinPointsPlugin] list. The
    /// handle slot returns null because nothing consumes it during collection.
    private static List<NekoExtensionPoint<?>> captureBuiltinRegistrations() {
        List<NekoExtensionPoint<?>> captured = new ArrayList<>();
        // The SAM method declares generic type parameters, which a lambda cannot implement, so use an anonymous class
        NekoExtensionRegistry registry = new NekoExtensionRegistry() {
            @Override
            public <R> NekoExtensionHandle<R> register(NekoExtensionPoint<R> extensionPoint) {
                captured.add(extensionPoint);
                return null;
            }
        };
        new NekoBuiltinPointsPlugin(new ScriptPropertyRegistry.Impl(), false)
                .registerPluginExtensionPoints(registry);
        return captured;
    }

    private static Method declaredHook(String name) {
        return Arrays.stream(NekoJSPlugin.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Hook " + name + " is not declared on NekoJSPlugin"));
    }

    private static Set<String> declaredMethodNames() {
        return Arrays.stream(NekoJSPlugin.class.getDeclaredMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());
    }
}
