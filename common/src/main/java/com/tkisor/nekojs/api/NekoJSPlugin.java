package com.tkisor.nekojs.api;

import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.data.AttachedData;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.plugin.NodeModuleRegister;
import com.tkisor.nekojs.api.plugin.PluginLifecycleRegister;
import com.tkisor.nekojs.api.preflight.ScriptPreflightRegistry;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleRegister;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceRegister;
import com.tkisor.nekojs.api.recipe.RecipeSchemaRegister;
import com.tkisor.nekojs.api.workspace.JSConfigModel;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.wrapper.DataGeneratorJS;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;

import java.util.Set;

/// Both loaders discover `@RegisterNekoJSPlugin`. Fabric scans NekoJS and mods that declare
/// it in `depends`, `recommends`, or `suggests`. Explicit `nekojs` entrypoints still work.
/// Higher priorities run first (default `1000`, core [#CORE_PRIORITY]). Ties sort by fully
/// qualified class name, then owner ID. For script compilers, register a named frontend
/// in [#registerScriptCompilers]. The host selects its ID per extension in `engine.toml`.
/// [ScriptCompilerRegistrar#replaceLanguage] only changes automatic matching.
///
/// Each [com.tkisor.nekojs.api.plugin.NekoExtensionPoint] collects contributions during bootstrap.
/// Implement [com.tkisor.nekojs.api.plugin.NekoExtensionProvider] to define new points.
///
/// - Bindings and conversions: [#registerBinding], [#registerAdapters].
/// - Recipes: [#registerRecipeNamespaces], [#registerRecipeSchemas].
/// - Declarations: [#registerProbeBackends], [#registerTypeDocs], [#registerNodeTypeDocs].
/// - Callback order: [#registerLifecycleHooks], [#registerRecipeLifecycleHooks].
public interface NekoJSPlugin {
    /// Priority reserved for the core plugin's adapters and bindings.
    int CORE_PRIORITY = Integer.MAX_VALUE;

    // Registration hooks: each extension point resolves conflicts during bootstrap.

    // ---- Event Groups ----

    /// Collects server event groups (e.g., `ServerEvents.*` / `PlayerEvents.*`).
    /// Each event declares its stable/versioned publications; the registry only collects and
    /// validates them. Source groups are not injected as globals, and defining a group alone does
    /// not register it. See [EventGroupRegistry] for merge and duplicate rules.
    default void registerEvents(EventGroupRegistry registry) {
    }

    /// Collects client event groups (visible only in client runtime, e.g., `ClientEvents.*`).
    /// Uses the same publication and merge rules as [#registerEvents(EventGroupRegistry)].
    default void registerClientEvents(EventGroupRegistry registry) {
    }

    // ---- Global Bindings and Parameter Conversion ----

    /// Registers global bindings (global names directly referenced by scripts, e.g., `Item`,
    /// `Ingredient`, `RecipeSchema`). Bindings can be Java classes, instances, or explicitly
    /// declared value types via `Binding.of(...)` (for preflight validation).
    default void registerBinding(BindingRegistry registry) {
    }

    /// Registers JS<->Java type adapters (automatic parameter conversion, e.g.,
    /// `string -> ItemStack`). Adapters also drive the generation of input aliases for Probe
    /// (e.g., `$ItemStack_`).
    default void registerAdapters(JSTypeAdapterRegistry registry) {
    }

    // ---- Script Languages and File Properties ----

    /// Registers script compilers (language frontends). Compilers are invoked during script
    /// loading and hot-reloading.
    default void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
    }

    /// Collects preflight providers independently of the language frontend.
    default void registerScriptPreflights(ScriptPreflightRegistry registry) {
    }

    /// Registers script properties (e.g., `AFTER`, `MODLOADED`, `DISABLE`, `PRIORITY` file header
    /// properties).
    default void registerScriptProperties(ScriptPropertyRegistry registry) {
    }

    // ---- Type Declarations and Documentation (probe / completion) ----

    /// Registers type documentation (supplements explanations and examples for script-side types,
    /// included in Probe output and completion).
    default void registerTypeDocs(TypeDocsRegister registry) {
    }

    /// Registers completion declarations for node modules (e.g., `declare module 'node:xxx' {...}`).
    /// Paired with [#registerNodeModules]: the former provides the module implementation, this
    /// method provides the module type declaration.
    default void registerNodeTypeDocs(TypeDocsRegister registry) {
    }

    /// Registers plugin-custom JS modules (CommonJS style), loadable via `require('moduleId')` in
    /// scripts. Completion declarations must be registered separately via [#registerNodeTypeDocs]
    /// with `declare module` declarations.
    default void registerNodeModules(NodeModuleRegister registry) {
    }

    /// Registers Probe backends (registered by `(languageId, name)`). The same `(language, name)`
    /// pair conflicts at the end of bootstrap; the command `/nekojs probe [language] [name]` can
    /// be used to specify which backends to run.
    default void registerProbeBackends(ProbeBackendRegistry registry) {
    }

    // ---- Recipes ----

    /// Registers recipe namespace Java handlers -- the method implementation layer for
    /// `event.recipes.<namespace>.<method>(...)`. Public handler methods are script-callable recipe
    /// methods (e.g., `shaped`, `shapeless`, `smelting`), with method arguments automatically
    /// converted via registered `JSTypeAdapter`s.
    ///
    /// ```java
    /// registry.register(new RecipeNamespaceEntry(
    ///         "mytech",
    ///         event -> new MachineRecipeHandler((RecipeEventJS) event),
    ///         MachineRecipeHandler.class));
    /// ```
    default void registerRecipeNamespaces(RecipeNamespaceRegister registry) {
    }

    /// Registers (or overrides) recipe type schema definitions -- field and constructor descriptions
    /// for `event.recipes.<ns>.<type>(...)`. Priority (highest to lowest): script-side
    /// `event.registerSchema` > data-driven > this method (plugin) > platform auto-scanning.
    /// Useful for fixing field misidentifications during auto-scanning or providing precise schemas
    /// for types that cannot be auto-scanned.
    default void registerRecipeSchemas(RecipeSchemaRegister registry) {
    }

    /// Adds recipe hooks after bootstrap registers [#beforeRecipeLoading] and [#afterRecipes].
    /// Calling `super` is optional and does not register those callbacks twice.
    default void registerRecipeLifecycleHooks(RecipeLifecycleRegister registry) {
    }

    // ---- Lifecycle Registration ----

    /// Adds hooks after bootstrap registers [#init], [#initStartup], [#afterInit],
    /// [#beforeScriptsLoaded] and [#afterScriptsLoaded]. Calling `super` is optional and does
    /// not register those callbacks twice.
    default void registerLifecycleHooks(PluginLifecycleRegister registry) {
    }

    // Lifecycle callbacks

    /// Triggered earliest: after plugin runtime bootstrap, before startup script loading.
    default void init() {
    }

    /// Triggered after startup script loading completes.
    default void initStartup() {
    }

    /// Triggered after all mod initialization completes (corresponds to NeoForge `FMLLoadCompleteEvent`).
    default void afterInit() {
    }

    /// Triggered before scripts of a certain type load (includes initial load and full reload,
    /// excludes single-file hot-reload).
    default void beforeScriptsLoaded(ScriptType type) {
    }

    /// Triggered after scripts of a certain type load (includes initial load and full reload,
    /// excludes single-file hot-reload).
    default void afterScriptsLoaded(ScriptType type) {
    }

    /// Triggered before recipe loading (before datagen and script recipe parsing begin).
    default void beforeRecipeLoading(RecipeLifecycleContext context) {
    }

    /// Triggered after all recipe registration completes.
    default void afterRecipes(RecipeLifecycleContext context) {
    }

    // Platform callbacks run directly when their events occur.

    /// Mounts custom memory data to `MinecraftServer`. Triggered lazily by the platform on the
    /// first access to `server.data`. Purely in-memory, not persisted; use `pdata` for
    /// persistence. Use `(MinecraftServer) data.getParent()` when the host is needed.
    default void attachServerData(AttachedData<?> data) {
    }

    /// Mounts custom memory data to `Level`. Triggered lazily by the platform on the first access
    /// to `level.data`. Purely in-memory, not persisted; use `pdata` for persistence.
    default void attachLevelData(AttachedData<?> data) {
    }

    /// Mounts custom memory data to `Player`. Triggered lazily by the platform on the first access
    /// to `player.data`. Purely in-memory, not persisted; use `pdata` for persistence.
    default void attachPlayerData(AttachedData<?> data) {
    }

    /// Generates datapack data (written to `<gameDir>/nekojs/data`, takes effect on server
    /// resource reload). Triggered before `ServerEvents.generateData` script events, sharing the
    /// same generator instance with scripts.
    default void generateData(DataGeneratorJS generator) {
    }

    /// Generates resource pack assets (written to `<gameDir>/nekojs/assets`, takes effect on
    /// client resource reload). Triggered before `ClientEvents.generateAssets` script events,
    /// sharing the same generator instance with scripts.
    default void generateAssets(DataGeneratorJS generator) {
    }

    /// Contributes entries to `<gameDir>/nekojs/assets/lang/<lang>.json`. Each plugin receives one
    /// call per language requested by any plugin via [#generatedLangs()] or by a keyed script listener.
    /// Filter on [LangGeneratorJS#getLang()] to restrict entries to one language.
    default void generateLang(LangGeneratorJS generator) {
    }

    /// Requests languages for [#generateLang], defaulting to `en_us` even without script listeners.
    /// Each code must match `[A-Za-z0-9_]{1,64}`. A null set or an invalid code rejects the entire
    /// batch before any language file is written.
    default Set<String> generatedLangs() {
        return Set.of("en_us");
    }

    /// Modifies a `jsconfig.json` model before writing it to disk (e.g., `paths`, `include`,
    /// `typeRoots`). Invoked as workspace generation walks each script directory (including
    /// `server`, `client`, `startup`, `test`, and discovered script packs); the resulting file is
    /// written only when `jsconfig.json` is missing on disk so existing user edits are preserved.
    default void modifyWorkspaceConfig(JSConfigModel model, String env) {
    }
}
