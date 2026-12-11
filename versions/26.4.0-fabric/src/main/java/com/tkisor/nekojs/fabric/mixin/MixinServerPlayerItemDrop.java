package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tkisor.nekojs.fabric.event.FabricItemEventBindingsV2;
import com.tkisor.nekojs.stage.StageGateEnforcer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 26.3 Fabric override for item-drop stage gate enforcement and {@code ItemEvents.dropped}:
 * Minecraft 26.3 removed {@code Player#drop(ItemStack, boolean)} and changed
 * {@code ServerPlayer#drop} to {@code drop(ItemStack, boolean, Prediction)} while death drops
 * bypass {@code drop(...)} via {@code Inventory#dropAll()} -> {@code createItemStackToDrop}.
 */
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayerItemDrop {

    @WrapMethod(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;")
    private ItemEntity nekojs$onDrop(ItemStack stack, boolean retainOwnership, Prediction prediction,
                                     Operation<ItemEntity> original) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        if (self.isDeadOrDying() || stack.isEmpty()) {
            return original.call(stack, retainOwnership, prediction);
        }
        if (!StageGateEnforcer.allowDropItem(self, stack)) {
            ItemStack restored = stack.copy();
            self.getInventory().add(restored);
            if (!restored.isEmpty() && self.containerMenu != null && self.containerMenu.getCarried().isEmpty()) {
                self.containerMenu.setCarried(restored);
            }
            self.inventoryMenu.broadcastChanges();
            if (self.containerMenu != null && self.containerMenu != self.inventoryMenu) {
                self.containerMenu.broadcastChanges();
            }
            return null;
        }
        if (FabricItemEventBindingsV2.postDropped(self, stack)) return null;
        return FabricItemEventBindingsV2.finishPlayerToss(self, stack,
                () -> original.call(stack, retainOwnership, prediction));
    }
}
