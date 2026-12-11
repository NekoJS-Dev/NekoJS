package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.3 Fabric override for {@code BlockEvents.farmlandTrample}: Minecraft 26.3 replaced the static
 * {@code FarmlandBlock.turnToDirt} call inside {@code fallOn} with the instance method
 * {@code FarmlandBlock#turnToBaseBlock}.
 */
@Mixin(FarmlandBlock.class)
public abstract class MixinFarmlandBlock {

    @Inject(method = "fallOn(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/Entity;D)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getBbWidth()F"),
            cancellable = true)
    private void nekojs$onTrample(Level level, BlockState state, BlockPos pos, Entity entity,
                                  double fallDistance, CallbackInfo ci) {
        if (level.isClientSide()) {
            return;
        }
        if (FabricBlockEventBindingsV2.postFarmlandTrample(
                level, pos, state, (float) fallDistance, entity)) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "fallOn(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/Entity;D)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/FarmlandBlock;turnToBaseBlock(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V"),
            require = 1, allow = 1)
    private void nekojs$convertTrampledFarmland(FarmlandBlock instance, Entity entity, BlockState state,
                                                Level level, BlockPos pos, Operation<Void> original,
                                                @Local(argsOnly = true) double fallDistance) {
        if (!FabricBlockEventBindingsV2.postStableFarmlandTrample(level, pos, state, (float) fallDistance, entity)) {
            original.call(instance, entity, state, level, pos);
        }
    }
}
