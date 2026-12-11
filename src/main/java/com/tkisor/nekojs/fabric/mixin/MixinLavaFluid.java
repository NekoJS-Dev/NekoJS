//? if fabric {
/*package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.LavaFluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Fabric hook for the fluid-hardening event (`BlockEvents.fluidPlaced`) inside
/// `LavaFluid#spreadTo` and `LavaFluid#randomTick`.
///
/// On MC 26.3+, `LavaFluid#spreadTo` calls `LevelAccessor#setBlockAndUpdate(BlockPos, BlockState)`
/// instead of `LevelAccessor#setBlock(BlockPos, BlockState, int)`.
@Mixin(LavaFluid.class)
public abstract class MixinLavaFluid {

    private static final String SPREAD_TO = "spreadTo(Lnet/minecraft/world/level/LevelAccessor;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/material/FluidState;)V";
    //? if >=26.3 {
    //private static final String SET_BLOCK = "Lnet/minecraft/world/level/LevelAccessor;setBlockAndUpdate"
    //        + "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z";
    //?} else {
    private static final String SET_BLOCK = "Lnet/minecraft/world/level/LevelAccessor;setBlock"
            + "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z";
    //?}

    @Inject(method = SPREAD_TO, at = @At(value = "INVOKE", target = SET_BLOCK),
            cancellable = true, require = 1, allow = 1)
    private void nekojs$beforeLavaSpreadToStone(LevelAccessor level, BlockPos pos, BlockState state,
                                                Direction direction, FluidState target, CallbackInfo ci) {
        if (!level.isClientSide() && FabricBlockEventBindingsV2.postFluidPlaced(level, pos,
                Blocks.STONE.defaultBlockState(), state)) {
            ci.cancel();
        }
    }

    //? if >=26.3 {
    //@WrapOperation(method = SPREAD_TO, at = @At(value = "INVOKE", target = SET_BLOCK), require = 1, allow = 1)
    //private boolean nekojs$onLavaSpreadToStone(LevelAccessor level, BlockPos pos, BlockState state,
    //                                           Operation<Boolean> original) {
    //    return original.call(level, pos, FabricBlockEventBindingsV2.stableFluidPlacementState(level, pos, state));
    //}
    //?} else {
    @WrapOperation(method = SPREAD_TO, at = @At(value = "INVOKE", target = SET_BLOCK), require = 1, allow = 1)
    private boolean nekojs$onLavaSpreadToStone(LevelAccessor level, BlockPos pos, BlockState state, int flags,
                                               Operation<Boolean> original) {
        return original.call(level, pos, FabricBlockEventBindingsV2.stableFluidPlacementState(level, pos, state), flags);
    }
    //?}

    @WrapOperation(method = "randomTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/material/FluidState;Lnet/minecraft/util/RandomSource;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate"
                            + "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"),
            require = 2, allow = 2)
    private boolean nekojs$onLavaSpreadFire(ServerLevel level, BlockPos pos, BlockState state,
                                            Operation<Boolean> original) {
        return original.call(level, pos, FabricBlockEventBindingsV2.stableFluidPlacementState(level, pos, state));
    }
}
*///?}
