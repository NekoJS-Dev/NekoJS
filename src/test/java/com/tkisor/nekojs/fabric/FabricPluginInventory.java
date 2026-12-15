package com.tkisor.nekojs.fabric;

import java.util.List;

/// Shares the production discovery result across the Fabric contract tests.
public final class FabricPluginInventory {
    private FabricPluginInventory() {}

    //? if fabric {
    /*private static final List<Class<?>> DISCOVERED = List.copyOf(FabricPluginLoader.builtinPlugins());
    *///?}

    public static List<Class<?>> builtins() {
        //? if fabric {
        /*return DISCOVERED;
        *///?} else {
        throw new AssertionError("Fabric discovery requested from a NeoForge test");
        //?}
    }
}
