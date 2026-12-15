//? if neoforge {
package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalog;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingExposure;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.data.ModuleBinding;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.bindings.static_access.NativeEventsJS;
import com.tkisor.nekojs.core.NekoJSCorePlugin;
import com.tkisor.nekojs.core.api.CoreManagedApiBootstrap;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.api.catalog.RegistryBuilderSurfaceEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that `NativeEvents` is a STARTUP-only NeoForge binding exported
/// through `nekojs/api/version`. It belongs to neither the stable API nor
/// the event-group catalog.
class NativeEventsLegacyTierCharacterizationTest {

    @Test
    void nativeEventsIsAStartupOnlyRawBinding() {
        BindingRegistry.BindingRegistryImpl startup =
                new BindingRegistry.BindingRegistryImpl(ScriptType.STARTUP).scopedTo("nekojs");
        new NekoJSCorePlugin().registerBinding(startup);
        assertTrue(startup.viewRegistered().containsKey("NativeEvents"),
                "NativeEvents must be registered in the STARTUP binding set (raw adapter face)");
        Binding binding = startup.viewRegistered().get("NativeEvents");
        assertTrue(binding.value() instanceof NativeEventsJS,
                "the binding value is the raw NativeEventsJS bridge");

        List<ModuleBinding> startupNativeEventsExports = startup.moduleBindings().stream()
                .filter(entry -> "NativeEvents".equals(entry.binding().name()))
                .toList();
        assertEquals(1, startupNativeEventsExports.size(),
                "NativeEvents must be exported once in STARTUP module bindings");
        ModuleBinding versionExport = startupNativeEventsExports.getFirst();
        assertEquals("nekojs/api/version", versionExport.moduleId(),
                "NativeEvents must be published under the nekojs/api/version module");
        assertEquals(BindingExposure.Category.VERSION, versionExport.category(),
                "NativeEvents module export must use BindingExposure.Category.VERSION");
        assertEquals(ScriptType.STARTUP, versionExport.scriptType(),
                "NativeEvents module export must stay scoped to STARTUP");
        assertSame(binding.value(), versionExport.binding().value(),
                "global and versioned module registrations share the same NativeEventsJS instance");
        assertFalse(startup.moduleBindings().stream()
                        .anyMatch(entry -> "NativeEvents".equals(entry.binding().name())
                                && entry.category() == BindingExposure.Category.STABLE),
                "NativeEvents must NOT be exported in BindingExposure.Category.STABLE");

        BindingRegistry.BindingRegistryImpl server =
                new BindingRegistry.BindingRegistryImpl(ScriptType.SERVER).scopedTo("nekojs");
        new NekoJSCorePlugin().registerBinding(server);
        assertFalse(server.viewRegistered().containsKey("NativeEvents"),
                "NativeEvents must NOT be registered outside STARTUP (STARTUP reload owns its lifecycle)");
        assertFalse(server.moduleBindings().stream()
                        .anyMatch(entry -> "NativeEvents".equals(entry.binding().name())),
                "NativeEvents must NOT be exported in SERVER module bindings");
    }

    @Test
    void catalogExposureStaysBindingOnlyAndNeverEntersManagedStable() {
        RuntimeWithNativeEvents runtime = new RuntimeWithNativeEvents();
        NekoScriptCatalogSnapshot minimal = new NekoScriptCatalogSnapshot(
                List.of(ScriptType.STARTUP),
                NekoScriptCatalog.bindings(runtime, ScriptType.STARTUP),
                NekoScriptCatalog.events(runtime),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), null, Map.of());

        assertTrue(minimal.bindings().stream()
                        .anyMatch(entry -> "NativeEvents".equals(entry.name()) && entry.scriptType() == ScriptType.STARTUP),
                "NativeEvents is observable in the STARTUP binding catalog");
        assertEquals(0, minimal.events().size(),
                "NativeEvents is not an event group: the events catalog has no NativeEvents entries");
        assertTrue(CoreManagedApiBootstrap.buildContractSymbols().stream()
                        .noneMatch(symbol -> "global:NativeEvents".equals(symbol.id().value())),
                "NativeEvents must never enter the portable-core managed surface");
    }

    @Test
    void declarationSourceIsTheTypeDocEntry() {
        List<TypeDocCatalogEntry> docs = new ArrayList<>();
        new NekoJSCorePlugin().registerTypeDocs(new TypeDocsRegister() {
            @Override
            public void register(TypeDocCatalogEntry entry) {
                docs.add(entry);
            }

            @Override
            public void registerManualDeclaration(ManualDeclarationCatalogEntry entry) {
            }
        });

        TypeDocCatalogEntry nativeEvents = docs.stream()
                .filter(d -> d.target().equals("NativeEvents"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "NativeEvents declaration source must be a TypeDocCatalogEntry binding doc"));
        assertEquals(ScriptType.STARTUP, nativeEvents.scriptType(),
                "the doc declares NativeEvents for the STARTUP side only");
        assertTrue(nativeEvents.description() != null && !nativeEvents.description().isBlank(),
                "the doc carries the raw/legacy capability description");
        assertTrue(!nativeEvents.examples().isEmpty(),
                "the doc carries the usage example (probe/completion source)");
    }

    /// Minimal runtime carrying only the `NativeEvents` STARTUP binding.
    private static final class RuntimeWithNativeEvents implements IPluginRuntime {
        @Override
        public Map<String, Binding> bindings(ScriptType type) {
            if (type == ScriptType.STARTUP) {
                NativeEventsJS bridge = new NativeEventsJS();
                return Map.of("NativeEvents", Binding.of("NativeEvents", bridge));
            }
            return Map.of();
        }

        @Override public Map<String, EventGroup> eventGroups() { return Map.of(); }
        @Override public List<JSTypeAdapter<?>> adapters() { return List.of(); }
        @Override public List<TypeDocCatalogEntry> typeDocs() { return List.of(); }
        @Override public List<ManualDeclarationCatalogEntry> manualDeclarations() { return List.of(); }
        @Override public List<RegistryBuilderSurfaceEntry> registryBuilderSurfaces() { return List.of(); }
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
}
//?}
