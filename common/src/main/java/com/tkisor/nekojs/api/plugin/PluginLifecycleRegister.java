package com.tkisor.nekojs.api.plugin;

import com.tkisor.nekojs.api.ScriptType;

import java.util.function.Consumer;

/// Registrar for plugin lifecycle hooks.
///
/// A [com.tkisor.nekojs.api.NekoJSPlugin] receives this registrar in `registerLifecycleHooks`.
/// Plugins usually do not need to call it directly: overriding the convenience callbacks on
/// [com.tkisor.nekojs.api.NekoJSPlugin] (`init`, `initStartup`, `afterInit`,
/// `beforeScriptsLoaded`, `afterScriptsLoaded`) is sufficient because `LifecyclePoint` always
/// registers them automatically during bootstrap.
///
/// Use this registrar directly when registering additional callbacks beyond the convenience hooks.
public interface PluginLifecycleRegister {

    /// Fires earliest: after runtime bootstrap completes and before startup scripts load.
    void onInit(Runnable hook);

    /// Fires after startup scripts have loaded.
    void onInitStartup(Runnable hook);

    /// Fires after all mods finish initialization (for example `FMLLoadCompleteEvent` on NeoForge).
    void onAfterInit(Runnable hook);

    /// Fires before each load of one script type; covers initial load and full reloads, not
    /// single-file hot reload.
    void onBeforeScriptsLoaded(Consumer<ScriptType> hook);

    /// Fires after scripts of one script type load; covers initial load and full reloads, not
    /// single-file hot reload.
    void onAfterScriptsLoaded(Consumer<ScriptType> hook);
}
