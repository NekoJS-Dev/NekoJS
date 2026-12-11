package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.IgniteDispenseBehavior;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IgniteDispenseBehavior.class)
public abstract class MixinDispenserToolModification {

    @Inject(method = "tryIgnite(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;"
                    + "setValue(Lnet/minecraft/world/level/block/state/properties/Property;"
                    + "Ljava/lang/Comparable;)Ljava/lang/Object;"), cancellable = true, require = 1, allow = 1)
    private static void nekojs$onLightBlock(ItemStack dispensed, ServerLevel level, BlockPos targetPos,
                                            Direction facing, BlockState target, CallbackInfoReturnable<Boolean> cir) {
        if (FabricBlockEventBindingsV2.postToolModification(level, targetPos, target, null)) {
            cir.setReturnValue(false);
        }
    }
}
