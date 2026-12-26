//? if fabric {
/*package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
//? if <26.3 {
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//?}
import com.tkisor.nekojs.fabric.event.FabricItemEventBindingsV2;
import com.tkisor.nekojs.stage.StageGateEnforcer;
import net.minecraft.server.level.ServerPlayer;
//? if >=26.3 {
//import net.minecraft.util.Prediction;
//?}
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
//? if <26.3 {
import org.spongepowered.asm.mixin.injection.At;
//?}

/// Fabric hook for item-drop stage gate enforcement and `ItemEvents.dropped`.
///
/// On MC `<26.3`, hooks `ServerPlayer#drop(ItemStack, boolean, boolean)` and `ServerPlayer#drop(boolean)`.
/// On MC `>=26.3`, `Player#drop(ItemStack, boolean)` was removed and `ServerPlayer#drop` takes
/// `(ItemStack, boolean, Prediction)` while death drops bypass `drop(...)` via `Inventory#dropAll()`.
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayerItemDrop {

    @Unique
    private ItemStack nekojs$restoringDeniedDrop;

    @Unique
    private void nekojs$restoreDeniedDrop(ServerPlayer player, ItemStack stack) {
        ItemStack overflow = FabricItemEventBindingsV2.restoreDeniedDrop(player, stack);
        if (!overflow.isEmpty()) {
            // Vanilla may call drop again when no slot can hold an already detached stack.
            ItemStack previous = nekojs$restoringDeniedDrop;
            nekojs$restoringDeniedDrop = overflow;
            try {
                //? if >=26.3 {
                //player.getInventory().placeItemBackInInventory(overflow, Prediction.SERVER_ONLY);
                //?} else {
                player.getInventory().placeItemBackInInventory(overflow);
                //?}
            } finally {
                nekojs$restoringDeniedDrop = previous;
            }
        }
        player.inventoryMenu.broadcastChanges();
        if (player.containerMenu != null && player.containerMenu != player.inventoryMenu) {
            player.containerMenu.broadcastChanges();
        }
    }

    //? if >=26.3 {
    //@WrapMethod(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;")
    //private ItemEntity nekojs$onDrop(ItemStack stack, boolean retainOwnership, Prediction prediction,
    //                                 Operation<ItemEntity> original) {
    //    ServerPlayer self = (ServerPlayer) (Object) this;
    //    if (nekojs$restoringDeniedDrop == stack || self.isDeadOrDying() || stack.isEmpty()) {
    //        return original.call(stack, retainOwnership, prediction);
    //    }
    //    if (!StageGateEnforcer.allowDropItem(self, stack)) {
    //        nekojs$restoreDeniedDrop(self, stack);
    //        return null;
    //    }
    //    if (FabricItemEventBindingsV2.postDropped(self, stack)) return null;
    //    return FabricItemEventBindingsV2.finishPlayerToss(self, stack,
    //            () -> original.call(stack, retainOwnership, prediction));
    //}
    //?} else {
    @WrapOperation(method = "drop(Z)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;drop(Lnet/minecraft/world/item/ItemStack;ZZ)Lnet/minecraft/world/entity/item/ItemEntity;"))
    private ItemEntity nekojs$hotbarToss(ServerPlayer player, ItemStack stack, boolean spread, boolean retainOwnership,
                                         Operation<ItemEntity> original) {
        return FabricItemEventBindingsV2.withPlayerToss(player, stack,
                () -> original.call(player, stack, spread, retainOwnership));
    }

    @WrapMethod(method = "drop(Lnet/minecraft/world/item/ItemStack;ZZ)Lnet/minecraft/world/entity/item/ItemEntity;")
    private ItemEntity nekojs$onDrop(ItemStack stack, boolean spread, boolean retainOwnership,
                                     Operation<ItemEntity> original) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        boolean playerToss = FabricItemEventBindingsV2.takePlayerToss(self, stack);
        if (nekojs$restoringDeniedDrop == stack || self.isDeadOrDying() || stack.isEmpty()) {
            // Death drops and overflow restoration bypass player toss gates and events.
            return playerToss
                    ? FabricItemEventBindingsV2.finishPlayerToss(self, stack, () -> original.call(stack, spread, retainOwnership))
                    : original.call(stack, spread, retainOwnership);
        }
        if (!StageGateEnforcer.allowDropItem(self, stack)) {
            nekojs$restoreDeniedDrop(self, stack);
            return null;
        }
        if (FabricItemEventBindingsV2.postDropped(self, stack)) return null;
        return playerToss
                ? FabricItemEventBindingsV2.finishPlayerToss(self, stack, () -> original.call(stack, spread, retainOwnership))
                : original.call(stack, spread, retainOwnership);
    }
    //?}
}
*///?}
