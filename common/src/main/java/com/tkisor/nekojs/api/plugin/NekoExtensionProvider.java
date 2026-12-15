package com.tkisor.nekojs.api.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;

/// Registers custom extension points alongside the built-in points. Bootstrap calls
/// [#registerPluginExtensionPoints] once per provider in plugin order, after the built-ins.
/// [NekoExtensionRegistry#register] returns a [NekoExtensionHandle] for each point.
/// It throws [IllegalStateException] outside the callback and [IllegalArgumentException]
/// for duplicate IDs, including built-in IDs.
///
/// Missing required dependencies and cycles fail before collection. Present optional
/// dependencies also determine execution order. Each enabled point collects matching
/// plugins in plugin order. See [NekoExtensionPoint] for the collection lifecycle.
public interface NekoExtensionProvider extends NekoJSPlugin {

    /// Registers the extension points defined by this plugin.
    ///
    /// @param registry bootstrap registry writable only during this callback
    void registerPluginExtensionPoints(NekoExtensionRegistry registry);
}
