package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tkisor.nekojs.bindings.event.EntityEvents;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.fabric.event.FabricEntityEventBindingsV2;
import com.tkisor.nekojs.fabric.event.FabricItemEventBindingsV2;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/// Reports completed server-side item use. `ItemEvents.foodEaten` also fires for non-food
/// items; `event.isFood()` checks for the `FOOD` data component.
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntityUseItemFinish {

    // Capture the stack, hand and remaining ticks before vanilla can consume the item.
    // Notify listeners only after finishUsingItem returns.
    @WrapOperation(method = "completeUsingItem()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack nekojs$onCompleteUsingItem(ItemStack stack, Level level, LivingEntity entity,
                                                  Operation<ItemStack> original) {
        if (level.isClientSide() || (!EntityEvents.USE_FINISHED.hasListeners() && !ItemEvents.FOOD_EATEN.hasListeners())) {
            return original.call(stack, level, entity);
        }
        ItemStack used = stack.copy();
        int remainingTicks = entity.getUseItemRemainingTicks();
        InteractionHand hand = entity.getUsedItemHand();
        ItemStack result = original.call(stack, level, entity);
        FabricEntityEventBindingsV2.postUseItemFinished(entity, used, remainingTicks);
        FabricItemEventBindingsV2.postFoodEaten(entity, used, hand);
        return result;
    }
}
