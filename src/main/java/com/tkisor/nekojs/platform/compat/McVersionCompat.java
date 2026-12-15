package com.tkisor.nekojs.platform.compat;

import net.minecraft.world.entity.EntityType;

/// Resolves shared 26.x symbols that differ across Minecraft versions. All
/// referenced types must load on a dedicated server. Use [McClientCompat]
/// for client-only APIs. The 1.21.1 node does not provide this service.
public final class McVersionCompat {

    private static final Impl IMPL = CompatServiceLoader.loadUnique(
            Impl.class,
            McVersionCompat.class.getClassLoader(),
            "a per-version impl in the 26.1/26.2 nodes, NeoForge or Fabric (META-INF/services)");

    private McVersionCompat() {}

    public static Impl get() {
        return IMPL;
    }

    public interface Impl {
        EntityType<?> lightningBoltType();
    }
}
