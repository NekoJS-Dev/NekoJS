package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricPlayerEventBindings;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.item.ItemStack;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Reports smelted items taken from a furnace, blast furnace or smoker result slot.
/// Read the count before vanilla resets it: a zero count is not a take.
/// Campfires have no result slot.
@Mixin(FurnaceResultSlot.class)
public abstract class FurnaceResultSlotMixin {

    @Shadow private int removeCount;

    @Shadow private Player player;

    @Inject(method = "checkTakeAchievements(Lnet/minecraft/world/item/ItemStack;)V", at = @At("HEAD"))
    private void nekojs$onSmeltedTake(ItemStack carried, CallbackInfo ci) {
        if (removeCount > 0) {
            FabricPlayerEventBindings.postSmelted(player, carried);
        }
    }

    @Inject(method = "checkTakeAchievements(Lnet/minecraft/world/item/ItemStack;)V",
            at = @At(value = "FIELD", target = "Lnet/minecraft/world/inventory/FurnaceResultSlot;removeCount:I",
                    opcode = Opcodes.PUTFIELD), require = 1, allow = 1)
    private void nekojs$afterSmeltingRewards(ItemStack carried, CallbackInfo ci) {
        if (removeCount != 0) FabricPlayerEventBindings.postStableResultTake(player, carried, null);
    }
}
