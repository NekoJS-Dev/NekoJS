package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.fabric.event.FabricItemEventBindingsV2;
import com.tkisor.nekojs.stage.StageGateEnforcer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Checks pickup eligibility before Fabric adds items to the inventory.
/// The stable event reports the amount actually picked up, including partial pickups.
/// The versioned post event fires after the item entity is removed.
@Mixin(ItemEntity.class)
public abstract class MixinItemEntityPickup {

    @Inject(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V", at = @At("HEAD"), cancellable = true)
    private void nekojs$onPlayerTouchPre(Player player, CallbackInfo ci) {
        ItemEntity self = (ItemEntity) (Object) this;
        if (self.level().isClientSide()) {
            return;
        }
        if (!StageGateEnforcer.allowPickUpItem(player, self.getItem())) {
            ci.cancel();
            return;
        }
        if (FabricItemEventBindingsV2.postCanPickUp(player, self)) {
            ci.cancel();
            return;
        }
    }

    @WrapOperation(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean nekojs$onInventoryPickup(Inventory inventory, ItemStack stack, Operation<Boolean> original,
                                             Player player) {
        if (!ItemEvents.PICKED_UP.hasStableModuleListeners(ScriptType.SERVER)) {
            return original.call(inventory, stack);
        }
        ItemStack pickedUp = stack.copy();
        boolean added = original.call(inventory, stack);
        pickedUp.shrink(stack.getCount());
        if (added && !pickedUp.isEmpty()) {
            FabricItemEventBindingsV2.postStablePickedUp(player, (ItemEntity) (Object) this, pickedUp);
        }
        return added;
    }

    @Inject(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V", at = @At("TAIL"))
    private void nekojs$onPlayerTouchPost(Player player, CallbackInfo ci) {
        ItemEntity self = (ItemEntity) (Object) this;
        if (!self.level().isClientSide() && self.isRemoved()) {
            FabricItemEventBindingsV2.postPickedUp(player, self);
        }
    }
}
