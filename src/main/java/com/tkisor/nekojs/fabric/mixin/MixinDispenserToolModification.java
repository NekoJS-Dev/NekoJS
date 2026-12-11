//? if fabric {
/*package com.tkisor.nekojs.fabric.mixin;

//? if <26.4 {
import com.llamalad7.mixinextras.sugar.Local;
//?}
import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import net.minecraft.core.BlockPos;
//? if >=26.4 {
//import net.minecraft.core.Direction;
//import net.minecraft.core.dispenser.IgniteDispenseBehavior;
//?} else {
import net.minecraft.core.dispenser.BlockSource;
//? if >=26.2 {
//import net.minecraft.core.dispenser.FlintAndSteelDispenseItemBehavior;
//?}
import net.minecraft.core.dispenser.OptionalDispenseItemBehavior;
//?}
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/// Fabric hook for dispenser flint-and-steel / ignite block modification events across 26.1.2-26.4.0.
//? if >=26.4 {
//@Mixin(IgniteDispenseBehavior.class)
//public abstract class MixinDispenserToolModification {
//
//    @Inject(method = "tryIgnite(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/server/level/ServerLevel;"
//            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/block/state/BlockState;)Z",
//            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;"
//                    + "setValue(Lnet/minecraft/world/level/block/state/properties/Property;"
//                    + "Ljava/lang/Comparable;)Ljava/lang/Object;"), cancellable = true, require = 1, allow = 1)
//    private static void nekojs$onLightBlock(ItemStack dispensed, ServerLevel level, BlockPos targetPos,
//                                            Direction facing, BlockState target, CallbackInfoReturnable<Boolean> cir) {
//        if (FabricBlockEventBindingsV2.postToolModification(level, targetPos, target, null)) {
//            cir.setReturnValue(false);
//        }
//    }
//}
//?} else {
//? if >=26.2 {
//@Mixin(FlintAndSteelDispenseItemBehavior.class)
//?} else {
@Mixin(targets = "net.minecraft.core.dispenser.DispenseItemBehavior$5")
//?}
public abstract class MixinDispenserToolModification extends OptionalDispenseItemBehavior {

    @Inject(method = "execute(Lnet/minecraft/core/dispenser/BlockSource;Lnet/minecraft/world/item/ItemStack;)"
            + "Lnet/minecraft/world/item/ItemStack;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;"
                    + "setValue(Lnet/minecraft/world/level/block/state/properties/Property;"
                    + "Ljava/lang/Comparable;)Ljava/lang/Object;"), cancellable = true, require = 1, allow = 1)
    private void nekojs$onLightBlock(BlockSource source, ItemStack dispensed, CallbackInfoReturnable<ItemStack> cir,
                                     @Local ServerLevel level, @Local BlockPos pos, @Local BlockState state) {
        if (FabricBlockEventBindingsV2.postToolModification(level, pos, state, null)) {
            setSuccess(false);
            cir.setReturnValue(dispensed);
        }
    }
}
//?}
*///?}
