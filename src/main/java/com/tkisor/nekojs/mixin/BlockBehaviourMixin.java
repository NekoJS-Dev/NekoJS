//? if neoforge {
package com.tkisor.nekojs.mixin;

import com.tkisor.nekojs.bindings.event.BlockEvents;
import com.tkisor.nekojs.event.level.RandomTickEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Posts [RandomTickEvent] at the block-state dispatch point so concrete block
/// overrides cannot bypass the hook. Only states with `isRandomlyTicking()` set
/// should trigger `BlockEvents.randomTick`.
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockBehaviourMixin {

    @Inject(method = "randomTick", at = @At("HEAD"))
    private void nekojs$fireRandomTick(ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
        if (!BlockEvents.RANDOM_TICK.hasListeners()) {
            return;
        }
        BlockState state = (BlockState) (Object) this;
        if (!state.isRandomlyTicking()) {
            return;
        }
        NeoForge.EVENT_BUS.post(new RandomTickEvent(level, pos, state, random));
    }
}
//?}
