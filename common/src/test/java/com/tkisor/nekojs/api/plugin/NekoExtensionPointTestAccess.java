package com.tkisor.nekojs.api.plugin;

import java.util.function.BiConsumer;

/// Test-only accessor for package-private [NekoExtensionPoint] spec fields needed by pairing checks.
public final class NekoExtensionPointTestAccess {

    private NekoExtensionPointTestAccess() {
    }

    public static Class<?> pluginType(NekoExtensionPoint<?> point) {
        return point.spec().pluginType();
    }

    public static BiConsumer<?, ?> collector(NekoExtensionPoint<?> point) {
        return point.spec().collector();
    }
}
