package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricPlayerEventBindings;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Dispatches `PlayerEvents.crafted` by result item ID. The versioned event fires
/// at the start of `checkTakeAchievements` when `removeCount > 0`. The stable
/// notification follows `ItemStack.onCraftedBy`.
@Mixin(ResultSlot.class)
public abstract class CraftingResultSlotMixin {

    @Shadow private int removeCount;

    @Shadow private Player player;

    @Shadow private CraftingContainer craftSlots;

    @Inject(method = "checkTakeAchievements(Lnet/minecraft/world/item/ItemStack;)V", at = @At("HEAD"))
    private void nekojs$onCraftedTake(ItemStack carried, CallbackInfo ci) {
        if (removeCount > 0) {
            FabricPlayerEventBindings.postCrafted(player, carried, craftSlots);
        }
    }

    @Inject(method = "checkTakeAchievements(Lnet/minecraft/world/item/ItemStack;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;onCraftedBy(Lnet/minecraft/world/entity/player/Player;I)V",
                    shift = At.Shift.AFTER), require = 1, allow = 1)
    private void nekojs$afterCraftedItem(ItemStack carried, CallbackInfo ci) {
        FabricPlayerEventBindings.postStableResultTake(player, carried, craftSlots);
    }
}
