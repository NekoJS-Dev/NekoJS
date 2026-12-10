package com.tkisor.nekojs.fabric.mixin;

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

/**
 * 26.3 Fabric override for {@code MixinLavaFluid}: Minecraft 26.3 changed the call inside
 * {@code LavaFluid#spreadTo} from {@code LevelAccessor#setBlock(BlockPos, BlockState, int)}
 * to {@code LevelAccessor#setBlockAndUpdate(BlockPos, BlockState)}.
 */
@Mixin(LavaFluid.class)
public abstract class MixinLavaFluid {

    private static final String SPREAD_TO = "spreadTo(Lnet/minecraft/world/level/LevelAccessor;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/material/FluidState;)V";
    private static final String SET_BLOCK_AND_UPDATE = "Lnet/minecraft/world/level/LevelAccessor;setBlockAndUpdate"
            + "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z";

    @Inject(method = SPREAD_TO, at = @At(value = "INVOKE", target = SET_BLOCK_AND_UPDATE),
            cancellable = true, require = 1, allow = 1)
    private void nekojs$beforeLavaSpreadToStone(LevelAccessor level, BlockPos pos, BlockState state,
                                                Direction direction, FluidState target, CallbackInfo ci) {
        if (!level.isClientSide() && FabricBlockEventBindingsV2.postFluidPlaced(level, pos,
                Blocks.STONE.defaultBlockState(), state)) {
            ci.cancel();
        }
    }

    @WrapOperation(method = SPREAD_TO, at = @At(value = "INVOKE", target = SET_BLOCK_AND_UPDATE), require = 1, allow = 1)
    private boolean nekojs$onLavaSpreadToStone(LevelAccessor level, BlockPos pos, BlockState state,
                                               Operation<Boolean> original) {
        return original.call(level, pos, FabricBlockEventBindingsV2.stableFluidPlacementState(level, pos, state));
    }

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
