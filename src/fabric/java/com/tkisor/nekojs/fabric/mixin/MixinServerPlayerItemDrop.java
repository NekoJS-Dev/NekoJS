package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tkisor.nekojs.fabric.event.FabricItemEventBindingsV2;
import com.tkisor.nekojs.stage.StageGateEnforcer;
import net.minecraft.server.level.ServerPlayer;
//? if >=26.3 {
/*import net.minecraft.util.Prediction;
*///?}
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/// Fabric hook for item-drop stage gate enforcement and `ItemEvents.dropped`: targets
/// `ServerPlayer#drop(ItemStack, boolean, boolean)`, the three-argument overload in 26.x where
/// both GUI drops (`Player#drop(ItemStack, boolean)`) and hotbar drops
/// (`ServerPlayer#drop(boolean)`) converge.
///
/// Because callers have already removed `stack` from the player's inventory or cursor before
/// invoking `drop`, denying a drop through [StageGateEnforcer#allowDropItem] restores a copy of
/// `stack` back into the player's inventory or cursor, falling back to
/// `Inventory#placeItemBackInInventory` under a re-entry guard so overflow is never silently lost.
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayerItemDrop {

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
//? if >=26.3 {
/*                    self.getInventory().placeItemBackInInventory(restored, Prediction.SERVER_ONLY);
*///?} else {
                    self.getInventory().placeItemBackInInventory(restored);
//?}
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
}
