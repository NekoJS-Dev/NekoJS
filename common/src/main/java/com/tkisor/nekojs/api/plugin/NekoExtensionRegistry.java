package com.tkisor.nekojs.api.plugin;

/// Registration target passed to [NekoExtensionProvider#registerPluginExtensionPoints].
public interface NekoExtensionRegistry {

    /// Registers one extension point and returns a [NekoExtensionHandle] that exposes its product
    /// after bootstrap completes.
    ///
    /// @throws NullPointerException     if `extensionPoint` is null
    /// @throws IllegalStateException    if the registration window is closed (the registry is frozen)
    /// @throws IllegalArgumentException if the extension point id is already registered in this bootstrap
    <R> NekoExtensionHandle<R> register(NekoExtensionPoint<R> extensionPoint);
}
