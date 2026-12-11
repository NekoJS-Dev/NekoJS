package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/// Fabric 26.4 hook for `BlockEvents.fluidPlaced` inside `LiquidBlock#shouldSpreadLiquid`.
/// 26.4 adds a third `Level.setBlockAndUpdate` branch converting water adjacent to blue ice into
/// `Blocks.BRITTLE_ICE` alongside the existing obsidian/cobblestone (ordinal 0) and basalt (ordinal 1) branches.
@Mixin(LiquidBlock.class)
public abstract class MixinLiquidBlock {

    private static final String HOST = "shouldSpreadLiquid(Lnet/minecraft/world/level/Level;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z";
    private static final String SET_BLOCK = "Lnet/minecraft/world/level/Level;setBlockAndUpdate"
            + "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z";

    @Inject(method = HOST, at = @At(value = "INVOKE", target = SET_BLOCK, ordinal = 0),
            cancellable = true, require = 1, allow = 1)
    private void nekojs$onFluidConvertObsidianCobble(Level level, BlockPos pos, BlockState state,
                                                     CallbackInfoReturnable<Boolean> cir) {
        if (level.isClientSide()) {
            return;
        }
        BlockState newState = level.getFluidState(pos).isSource()
                ? Blocks.OBSIDIAN.defaultBlockState()
                : Blocks.COBBLESTONE.defaultBlockState();
        if (FabricBlockEventBindingsV2.postFluidPlaced(level, pos, newState, state)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = HOST, at = @At(value = "INVOKE", target = SET_BLOCK, ordinal = 1),
            cancellable = true, require = 1, allow = 1)
    private void nekojs$onFluidConvertBasalt(Level level, BlockPos pos, BlockState state,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (!level.isClientSide() && FabricBlockEventBindingsV2.postFluidPlaced(level, pos,
                Blocks.BASALT.defaultBlockState(), state)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = HOST, at = @At(value = "INVOKE", target = SET_BLOCK, ordinal = 2),
            cancellable = true, require = 1, allow = 1)
    private void nekojs$onFluidConvertBrittleIce(Level level, BlockPos pos, BlockState state,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (!level.isClientSide() && FabricBlockEventBindingsV2.postFluidPlaced(level, pos,
                Blocks.BRITTLE_ICE.defaultBlockState(), state)) {
            cir.setReturnValue(true);
        }
    }

    @WrapOperation(method = HOST, at = @At(value = "INVOKE", target = SET_BLOCK), require = 3, allow = 3)
    private boolean nekojs$onFluidHardening(Level level, BlockPos pos, BlockState state,
                                            Operation<Boolean> original) {
        return original.call(level, pos, FabricBlockEventBindingsV2.stableFluidPlacementState(level, pos, state));
    }
}
