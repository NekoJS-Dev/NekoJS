package com.tkisor.nekojs.api.plugin;

import com.tkisor.nekojs.api.ScriptType;

import java.util.function.Consumer;

/// Registers additional callbacks in `registerLifecycleHooks`. The convenience callbacks on
/// [com.tkisor.nekojs.api.NekoJSPlugin] are registered automatically.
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
