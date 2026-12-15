package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.redstone.Orientation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Intercepts server updates to all neighbors or to all except one direction.
/// The position identifies the notification origin, not each neighbor. A stable listener
/// can cancel the whole update. Without listeners the binding skips the state lookup.
@Mixin(ServerLevel.class)
public abstract class MixinNeighborUpdater {

    @Inject(method = "updateNeighborsAt(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V",
            at = @At("HEAD"), cancellable = true)
    private void nekojs$onNotifyAllNeighbors(BlockPos pos, Block sourceBlock, CallbackInfo ci) {
        if (FabricBlockEventBindingsV2.postNeighborNotify((ServerLevel) (Object) this, pos, sourceBlock, null)) {
            ci.cancel();
        }
    }

    @Inject(method = "updateNeighborsAtExceptFromFacing(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/redstone/Orientation;)V",
            at = @At("HEAD"), cancellable = true)
    private void nekojs$onNotifyNeighborsExcept(BlockPos pos, Block sourceBlock, Direction skipDirection,
                                                 Orientation orientation, CallbackInfo ci) {
        if (FabricBlockEventBindingsV2.postNeighborNotify((ServerLevel) (Object) this, pos, sourceBlock, orientation)) {
            ci.cancel();
        }
    }
}
