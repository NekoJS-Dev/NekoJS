package com.tkisor.nekojs.api.plugin;

import java.util.Objects;

/// Static accessor for the current [IPluginRuntime].
///
/// Installed once per process during plugin runtime bootstrap and read by API-layer consumers
/// that must not depend on `core.plugin.NekoPluginRuntime` directly. Routine script reloads reuse
/// this runtime rather than re-bootstrapping plugins.
public final class NekoRuntimeAccess {
    private static volatile IPluginRuntime runtime;

    private NekoRuntimeAccess() {}

    public static void set(IPluginRuntime rt) {
        var previous = runtime;
        BootstrapRollback.onFailure(() -> { if (runtime == rt) runtime = previous; });
        runtime = Objects.requireNonNull(rt, "rt");
    }

    public static IPluginRuntime get() {
        if (runtime == null) {
            throw new IllegalStateException("NekoRuntimeAccess not initialized — has bootstrap run?");
        }
        return runtime;
    }
}
