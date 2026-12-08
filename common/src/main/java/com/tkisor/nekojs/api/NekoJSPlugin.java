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

/// Entry point for NekoJS plugins.
///
/// Override the built-in registration and callback hooks on this interface to extend NekoJS.
/// Each built-in `register*` hook is backed by a built-in
/// [com.tkisor.nekojs.api.plugin.NekoExtensionPoint] collected during bootstrap. To define custom
/// extension points for downstream plugins, also implement
/// [com.tkisor.nekojs.api.plugin.NekoExtensionProvider].
///
/// Plugin discovery is loader-specific: NeoForge discovers `@RegisterNekoJSPlugin` classes via
/// FML annotation scanning, whereas Fabric loads its built-in plugin list and discovers
/// third-party plugins through the `nekojs` entrypoint in `fabric.mod.json`. Load priority is
/// controlled by `@RegisterNekoJSPlugin(priority=...)` (higher values load first, default `1000`);
/// the built-in CorePlugin uses [#CORE_PRIORITY] so core infrastructure (adapters/bindings) is
/// ready first. Plugins with the same priority are ordered deterministically by implementation
/// class FQN and then owner ID (both lexicographically); prefer explicit replace/override APIs
/// (e.g. [ScriptCompilerRegistrar#replaceLanguage]) rather than relying on tie-break order.
///
/// Hooks are divided into three categories:
/// - **Collection-based registration hooks (`register*`):** collected into the corresponding
///   extension point accumulator during bootstrap; conflicts are resolved by that channel's
///   accumulator rules (e.g., event groups merge disjoint event names and reject duplicate events).
/// - **Convenience lifecycle callbacks:** [#init], [#initStartup], [#afterInit],
///   [#beforeScriptsLoaded], [#afterScriptsLoaded], [#beforeRecipeLoading], and [#afterRecipes]
///   are automatically collected by the `nekojs:lifecycle` and `nekojs:recipe_lifecycle` extension
///   points during bootstrap; overriding them takes effect without calling the corresponding
///   `register*LifecycleHooks` method.
/// - **Platform direct callbacks:** `attach*Data`, `generate*` (with [#generatedLangs]), and
///   [#modifyWorkspaceConfig] are invoked directly by the platform when the corresponding event
///   occurs (not collected through an extension point); overrides take effect immediately.
///
/// Relationship with script-side capabilities (can be used together; plugin priority may be higher
/// or lower depending on the extension point):
/// - Global bindings / input aliases -> [#registerBinding] / [#registerAdapters];
/// - Recipe namespaces (`event.recipes.<ns>.<type>(...)`) -> [#registerRecipeNamespaces] (Java
///   handler) / [#registerRecipeSchemas] (schema definition) / script-side `event.registerSchema`
///   (runtime registration, highest priority);
/// - Probe type declarations -> [#registerProbeBackends] / [#registerTypeDocs] /
///   [#registerNodeTypeDocs].
public interface NekoJSPlugin {
    /// Core builtin plugin priority -- guarantees earliest load (adapters/bindings register first).
    int CORE_PRIORITY = Integer.MAX_VALUE;

    // =====================================================================================
    // Registration side (collection-based hooks): collected during bootstrap; conflicts are resolved by each channel's accumulator.
    // =====================================================================================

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

    /// Registers additional recipe lifecycle hooks.
    ///
    /// The convenience callbacks [#beforeRecipeLoading] and [#afterRecipes] are always collected
    /// automatically by the `nekojs:recipe_lifecycle` extension point before this hook runs, so
    /// overriding this method without calling `super` does not disconnect them (and calling `super`
    /// does not register them twice).
    default void registerRecipeLifecycleHooks(RecipeLifecycleRegister registry) {
    }

    // ---- Lifecycle Registration ----

    /// Registers additional plugin lifecycle hooks.
    ///
    /// The convenience callbacks [#init], [#initStartup], [#afterInit], [#beforeScriptsLoaded],
    /// and [#afterScriptsLoaded] are always collected automatically by the `nekojs:lifecycle`
    /// extension point before this hook runs, so overriding this method without calling `super` does
    /// not disconnect them (and calling `super` does not register them twice).
    default void registerLifecycleHooks(PluginLifecycleRegister registry) {
    }

    // =====================================================================================
    // Convenience lifecycle callbacks -- automatically collected by `nekojs:lifecycle` and
    // `nekojs:recipe_lifecycle` during bootstrap; override to take effect without manual registration.
    // =====================================================================================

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

    // =====================================================================================
    // Platform direct callbacks -- invoked directly by the platform when an event occurs;
    // override to take effect immediately, no extension point registration required.
    // =====================================================================================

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

    /// Generates language entries (aggregated by language code, merged and written to
    /// `<gameDir>/nekojs/assets/lang/<lang>.json`). The platform triggers this once per language,
    /// for the union of languages in [#generatedLangs()] and script-keyed listeners.
    default void generateLang(LangGeneratorJS generator) {
    }

    /// Declares language codes for which this plugin's [#generateLang] should be called (e.g.,
    /// `en_us`).
    ///
    /// Direct-call hook (callback side), similar to `generateLang` -- override to take effect,
    /// **no pairing** extension point required, and it is **not** a general-purpose resource
    /// declaration system.
    ///
    /// Default `Set.of("en_us")`: even if no script registers a `ClientEvents.lang` listener,
    /// plugin callbacks will not be silently skipped. Explicit declaration is required for
    /// languages other than `en_us`; the platform unions this declaration with languages from
    /// script-keyed listeners and triggers for each. Return value must be a valid language code
    /// (`[A-Za-z0-9_]{1,64}`); invalid values are rejected before writing any language file.
    ///
    /// **[#generateLang] is triggered per language for the union**: once multiple languages appear
    /// in a round (including others' declarations or script listener languages), this plugin's
    /// `generateLang` will be called once for **each** language. Plugins producing only a single
    /// language must filter by [LangGeneratorJS#getLang()] in the callback, e.g.,
    /// `if (!"ja_jp".equals(generator.getLang())) return;`; otherwise its entries will be written
    /// into all language files.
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
