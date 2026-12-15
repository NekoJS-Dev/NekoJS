package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.tkisor.nekojs.bindings.event.PlayerEvents;
import com.tkisor.nekojs.fabric.event.FabricPlayerEventBindings;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/// Each `applyDamage` call keeps its own snapshot of the player's unbroken stack.
/// If the stack is broken or empty on return, `PlayerEvents.destroyed` receives
/// the pre-damage copy. The `useOn` wrapper also tracks stacks consumed by use.
@Mixin(ItemStack.class)
public abstract class ItemStackDestroyMixin {

    @Inject(method = "applyDamage(ILnet/minecraft/server/level/ServerPlayer;Ljava/util/function/Consumer;)V", at = @At("HEAD"))
    private void nekojs$snapshotBroken(int amount, ServerPlayer player, Consumer<Item> onBroken, CallbackInfo ci,
                                       @Share("beforeDamage") LocalRef<ItemStack> beforeDamage,
                                       @Share("equipmentDamage") LocalBooleanRef equipmentDamage) {
        ItemStack self = (ItemStack) (Object) this;
        if (player == null || !PlayerEvents.DESTROYED.hasListeners()) return;
        equipmentDamage.set(FabricPlayerEventBindings.takeEquipmentDamage(player, self));
        if (!self.isBroken()) beforeDamage.set(self.copy());
    }

    @Inject(method = "applyDamage(ILnet/minecraft/server/level/ServerPlayer;Ljava/util/function/Consumer;)V", at = @At("RETURN"))
    private void nekojs$onItemBroken(int amount, ServerPlayer player, Consumer<Item> onBroken, CallbackInfo ci,
                                     @Share("beforeDamage") LocalRef<ItemStack> beforeDamage,
                                     @Share("equipmentDamage") LocalBooleanRef equipmentDamage) {
        ItemStack snapshot = beforeDamage.get();
        if (snapshot == null || player == null) {
            return;
        }
        ItemStack self = (ItemStack) (Object) this;
        if (self.isBroken() || self.isEmpty()) {
            FabricPlayerEventBindings.postDestroyed(player, self, snapshot, equipmentDamage.get());
        }
    }

    @WrapOperation(method = "useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/Item;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"),
            require = 1, allow = 1)
    private InteractionResult nekojs$captureUseOn(Item item, UseOnContext context, Operation<InteractionResult> original) {
        if (!(context.getPlayer() instanceof ServerPlayer player)) return original.call(item, context);
        return FabricPlayerEventBindings.captureUseOnDestruction(player, (ItemStack) (Object) this,
                () -> original.call(item, context));
    }
}
