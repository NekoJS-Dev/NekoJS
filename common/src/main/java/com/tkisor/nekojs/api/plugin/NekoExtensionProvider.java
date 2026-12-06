package com.tkisor.nekojs.api.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;

/// Allows plugins to define custom extension points that run in the same bootstrap batch as the
/// built-in points.
///
/// A plugin implementing this interface receives one [#registerPluginExtensionPoints] callback
/// during the bootstrap registration phase. Through [NekoExtensionRegistry#register], it registers
/// any number of [NekoExtensionPoint] definitions and receives a [NekoExtensionHandle] for each.
///
/// **Registration lifetime:** the registry is writable only during the registration phase. The
/// engine first registers the 15 built-in points via `NekoBuiltinPointsPlugin`, then invokes each
/// provider in plugin list order, and finally freezes the registry. Calling
/// [NekoExtensionRegistry#register] after freeze throws [IllegalStateException].
///
/// **Id uniqueness:** every extension point id must be unique within a bootstrap run. Duplicate
/// ids (including collisions with built-in `nekojs:*` ids) throw [IllegalArgumentException].
///
/// **Execution order:** after freeze, bootstrap sorts all registered points topologically according
/// to [NekoExtensionPoint#dependencies()] and [NekoExtensionPoint#optionalDependencies()] (with
/// registration order used only as a deterministic tiebreaker for independent nodes). Missing
/// required dependencies and dependency cycles fail before any collection runs. For each enabled
/// point, the initializer runs once, matching plugins are collected in plugin list order, the
/// finisher produces the final product, [Sealable] accumulators are sealed, and the product is
/// published to [NekoExtensionContext], the returned [NekoExtensionHandle], and the runtime
/// product map.
public interface NekoExtensionProvider extends NekoJSPlugin {

    /// Registers the extension points defined by this plugin.
    ///
    /// @param registry bootstrap registry writable only during this callback
    void registerPluginExtensionPoints(NekoExtensionRegistry registry);
}
