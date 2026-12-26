package com.tkisor.nekojs.api.recipe.definition;

import com.tkisor.nekojs.api.plugin.BootstrapRollback;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/// Holds four layers of recipe type definitions, merged by [#current()].
///
/// ```text
///   auto-discovered (MinecraftRegistry scan)  <- lowest priority
///   plugin overrides (registerRecipeSchemas)  |
///   data-driven JSON (data pack definitions)  |
///   script-registered (event.registerSchema)  <- highest priority
/// ```
public final class RecipeTypeDefinitionStorage {
    private static volatile RecipeTypeDefinitionRegistry dataDriven = RecipeTypeDefinitionRegistry.EMPTY;
    private static volatile RecipeTypeDefinitionRegistry autoDiscovered = RecipeTypeDefinitionRegistry.EMPTY;
    private static volatile RecipeTypeDefinitionRegistry pluginOverrides = RecipeTypeDefinitionRegistry.EMPTY;
    private static volatile RecipeTypeDefinitionRegistry scriptSchemas = RecipeTypeDefinitionRegistry.EMPTY;

    private static final ThreadLocal<AtomicReference<RecipeTypeDefinitionRegistry>> SCRIPT_DRAFT = new ThreadLocal<>();

    private RecipeTypeDefinitionStorage() {}

    /// Merged non-script registry in priority order: data > plugin > auto.
    public static RecipeTypeDefinitionRegistry nonScript() {
        return autoDiscovered.merge(pluginOverrides).merge(dataDriven);
    }

    /// Merged registry in priority order: script > data > plugin > auto.
    ///
    /// While a thread-local script draft is active (during a recipe reload or candidate replay),
    /// the draft overlays [#nonScript()] instead of the last committed script layer.
    public static RecipeTypeDefinitionRegistry current() {
        AtomicReference<RecipeTypeDefinitionRegistry> draft = SCRIPT_DRAFT.get();
        RecipeTypeDefinitionRegistry activeScript = draft != null ? draft.get() : scriptSchemas;
        return nonScript().merge(activeScript);
    }

    /// Executes `action` with a fresh thread-local script schema draft isolated from the committed
    /// script layer, restoring any previous draft when `action` completes or throws.
    public static <T> T withScriptDraft(Supplier<T> action) {
        AtomicReference<RecipeTypeDefinitionRegistry> previous = SCRIPT_DRAFT.get();
        SCRIPT_DRAFT.set(new AtomicReference<>(RecipeTypeDefinitionRegistry.EMPTY));
        try {
            return action.get();
        } finally {
            if (previous == null) {
                SCRIPT_DRAFT.remove();
            } else {
                SCRIPT_DRAFT.set(previous);
            }
        }
    }

    /// Updates the current thread's draft. Does nothing outside [#withScriptDraft(Supplier)].
    public static void updateScriptDraft(RecipeTypeDefinitionRegistry registry) {
        AtomicReference<RecipeTypeDefinitionRegistry> draft = SCRIPT_DRAFT.get();
        if (draft != null) {
            draft.set(registry == null ? RecipeTypeDefinitionRegistry.EMPTY : registry);
        }
    }

    /// Sets data-driven definitions (from data pack JSON files). Called on server reload.
    public static void replace(RecipeTypeDefinitionRegistry registry) {
        dataDriven = registry == null ? RecipeTypeDefinitionRegistry.EMPTY : registry;
    }

    public static void setAutoDiscovered(RecipeTypeDefinitionRegistry registry) {
        autoDiscovered = registry == null ? RecipeTypeDefinitionRegistry.EMPTY : registry;
    }

    public static void setPluginOverrides(RecipeTypeDefinitionRegistry registry) {
        var previous = pluginOverrides;
        var next = registry == null ? RecipeTypeDefinitionRegistry.EMPTY : registry;
        BootstrapRollback.onFailure(() -> { if (pluginOverrides == next) pluginOverrides = previous; });
        pluginOverrides = next;
    }

    /// Sets script-registered definitions (`event.registerSchema`). Replaced wholesale per committed recipe run.
    public static void replaceScript(RecipeTypeDefinitionRegistry registry) {
        scriptSchemas = registry == null ? RecipeTypeDefinitionRegistry.EMPTY : registry;
    }
}
