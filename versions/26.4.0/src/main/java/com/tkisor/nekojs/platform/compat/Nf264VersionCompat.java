package com.tkisor.nekojs.platform.compat;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;

/// 26.4 NeoForge implementation of [McVersionCompat.Impl].
/// Registered through `META-INF/services/com.tkisor.nekojs.platform.compat.McVersionCompat$Impl`.
public final class Nf264VersionCompat implements McVersionCompat.Impl {

    @Override
    public EntityType<?> lightningBoltType() {
        return EntityTypes.LIGHTNING_BOLT;
    }
}
