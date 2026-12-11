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
//? if <26.3 {
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
//?}

/// Fabric hook for item-drop stage gate enforcement and `ItemEvents.dropped`.
///
/// On MC `<26.3`, hooks `ServerPlayer#drop(ItemStack, boolean, boolean)` and `ServerPlayer#drop(boolean)`.
/// On MC `>=26.3`, `Player#drop(ItemStack, boolean)` was removed and `ServerPlayer#drop` takes
/// `(ItemStack, boolean, Prediction)` while death drops bypass `drop(...)` via `Inventory#dropAll()`.
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayerItemDrop {

    //? if >=26.3 {
    //@WrapMethod(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;")
    //private ItemEntity nekojs$onDrop(ItemStack stack, boolean retainOwnership, Prediction prediction,
    //                                 Operation<ItemEntity> original) {
    //    ServerPlayer self = (ServerPlayer) (Object) this;
    //    if (self.isDeadOrDying() || stack.isEmpty()) {
    //        return original.call(stack, retainOwnership, prediction);
    //    }
    //    if (!StageGateEnforcer.allowDropItem(self, stack)) {
    //        ItemStack restored = stack.copy();
    //        self.getInventory().add(restored);
    //        if (!restored.isEmpty() && self.containerMenu != null && self.containerMenu.getCarried().isEmpty()) {
    //            self.containerMenu.setCarried(restored);
    //        }
    //        self.inventoryMenu.broadcastChanges();
    //        if (self.containerMenu != null && self.containerMenu != self.inventoryMenu) {
    //            self.containerMenu.broadcastChanges();
    //        }
    //        return null;
    //    }
    //    if (FabricItemEventBindingsV2.postDropped(self, stack)) return null;
    //    return FabricItemEventBindingsV2.finishPlayerToss(self, stack,
    //            () -> original.call(stack, retainOwnership, prediction));
    //}
    //?} else {
    @Unique
    private boolean nekojs$restoringDeniedDrop;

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
        if (nekojs$restoringDeniedDrop || self.isDeadOrDying() || stack.isEmpty()) {
            // Death drops and overflow restoration bypass player toss gates and events.
            return playerToss
                    ? FabricItemEventBindingsV2.finishPlayerToss(self, stack, () -> original.call(stack, spread, retainOwnership))
                    : original.call(stack, spread, retainOwnership);
        }
        if (!StageGateEnforcer.allowDropItem(self, stack)) {
            ItemStack restored = stack.copy();
            self.getInventory().add(restored);
            if (!restored.isEmpty()) {
                ItemStack carried = self.containerMenu.getCarried();
                if (carried.isEmpty()) {
                    self.containerMenu.setCarried(restored);
                    restored = ItemStack.EMPTY;
                } else if (ItemStack.isSameItemSameComponents(carried, restored)
                        && carried.getCount() < carried.getMaxStackSize()) {
                    int space = carried.getMaxStackSize() - carried.getCount();
                    int moved = Math.min(space, restored.getCount());
                    carried.grow(moved);
                    restored.shrink(moved);
                }
            }
            if (!restored.isEmpty()) {
                nekojs$restoringDeniedDrop = true;
                try {
                    self.getInventory().placeItemBackInInventory(restored);
                } finally {
                    nekojs$restoringDeniedDrop = false;
                }
            }
            self.inventoryMenu.broadcastChanges();
            if (self.containerMenu != self.inventoryMenu) {
                self.containerMenu.broadcastChanges();
            }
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
