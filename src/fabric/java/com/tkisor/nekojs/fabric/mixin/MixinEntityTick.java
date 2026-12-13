package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tkisor.nekojs.fabric.event.FabricEntityEventBindingsV2;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/// Dispatches `tickPre` and `tickPost` around the server's calls to `Entity.tick()`
/// and `Entity.rideTick()`. The passenger hook here targets versioned listeners.
@Mixin(ServerLevel.class)
public abstract class MixinEntityTick {

    @WrapOperation(method = "tickNonPassenger", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private void nekojs$tickEntity(Entity entity, Operation<Void> original) {
        FabricEntityEventBindingsV2.postTickPre(entity);
        original.call(entity);
        FabricEntityEventBindingsV2.postTickPost(entity);
    }

    @WrapOperation(method = "tickPassenger", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;rideTick()V"))
    private void nekojs$tickPassenger(Entity entity, Operation<Void> original) {
        FabricEntityEventBindingsV2.wrapVersionedPassengerTick(entity, original);
    }
}
