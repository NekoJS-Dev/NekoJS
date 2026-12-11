//? if fabric {
/*package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
//? if >=26.3 {
//import net.minecraft.world.entity.monster.Enderman;
//?} else {
import net.minecraft.world.entity.monster.EnderMan;
//?}
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/// Fabric hook for block placement events (`BlockEvents.placed` / `BlockEvents.entityPlaced`)
/// targeting `EndermanLeaveBlockGoal#canPlaceBlock`.
//? if >=26.3 {
//@Mixin(targets = "net.minecraft.world.entity.monster.Enderman$EndermanLeaveBlockGoal")
//?} else {
@Mixin(targets = "net.minecraft.world.entity.monster.EnderMan$EndermanLeaveBlockGoal")
//?}
public abstract class MixinEndermanLeaveBlockGoal {

    @Shadow
    @Final
    //? if >=26.3 {
    //private Enderman enderman;
    //?} else {
    private EnderMan enderman;
    //?}

    @Inject(method = "canPlaceBlock(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)Z",
            at = @At("RETURN"), cancellable = true)
    private void nekojs$onEndermanPlace(Level level, BlockPos pos, BlockState carried,
                                        BlockState targetState, BlockState belowState,
                                        BlockPos below, CallbackInfoReturnable<Boolean> cir) {
        if (level.isClientSide() || !cir.getReturnValueZ()) {
            return;
        }
        if (FabricBlockEventBindingsV2.postEndermanPlaced(level, pos, carried, belowState, enderman)) {
            cir.setReturnValue(false);
        }
    }
}
*///?}
