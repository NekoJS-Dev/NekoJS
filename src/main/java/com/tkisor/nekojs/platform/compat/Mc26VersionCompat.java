//? if >=26 {
package com.tkisor.nekojs.platform.compat;

import net.minecraft.world.entity.EntityType;
//? if >=26.2 {
/*import net.minecraft.world.entity.EntityTypes;
*///?}

/// Shared 26.x implementation of [McVersionCompat.Impl] for both NeoForge and Fabric.
/// Registered through `META-INF/services/com.tkisor.nekojs.platform.compat.McVersionCompat$Impl`.
public final class Mc26VersionCompat implements McVersionCompat.Impl {

    @Override
    public EntityType<?> lightningBoltType() {
//? if >=26.2 {
/*        return EntityTypes.LIGHTNING_BOLT;
*///?} else {
        return EntityType.LIGHTNING_BOLT;
//?}
    }
}
//?}
