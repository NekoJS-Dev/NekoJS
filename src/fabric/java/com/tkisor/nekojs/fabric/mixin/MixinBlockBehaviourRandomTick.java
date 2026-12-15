package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Posts the non-cancellable `BlockEvents.randomTick` directly on Fabric. NeoForge routes the
/// event through its native bus. Hook `BlockStateBase.randomTick` before dispatch to concrete
/// blocks, whose overrides can bypass the default implementation. Only states marked
/// `isRandomlyTicking()` qualify.
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class MixinBlockBehaviourRandomTick {

    @Inject(method = "randomTick(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V",
            at = @At("HEAD"))
    private void nekojs$onRandomTick(ServerLevel level, BlockPos pos, RandomSource random,
                                     CallbackInfo ci) {
        if (!FabricBlockEventBindingsV2.RANDOM_TICK.hasListeners()) {
            return;
        }
        BlockState state = (BlockState) (Object) this;
        if (!state.isRandomlyTicking()) {
            return;
        }
        FabricBlockEventBindingsV2.postRandomTick(level, pos, state, random);
    }
}
