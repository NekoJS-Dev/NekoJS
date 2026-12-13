package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.api.inject.EntityExtension;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;

/// Attaches [EntityExtension] to [Entity] on Fabric, matching NeoForge interface injection.
@Mixin(Entity.class)
public interface MixinEntity extends EntityExtension {
}
