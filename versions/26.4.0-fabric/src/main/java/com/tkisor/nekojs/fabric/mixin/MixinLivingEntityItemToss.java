package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tkisor.nekojs.fabric.event.FabricEntityEventBindings;
import com.tkisor.nekojs.fabric.event.FabricItemEventBindingsV2;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/// Fabric 26.4 drop-capture hooks: intercepts `LivingEntity#drop` for player tosses and
/// `Inventory#dropAll` / `EntityEquipment#dropAll` for 26.4 `keepInventory=false` player death drops,
/// which spawn `ItemEntity` directly via `createItemStackToDrop` + `Level#addFreshEntity`.
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntityItemToss {
    @WrapOperation(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
            require = 1, allow = 1)
    private boolean nekojs$routeDropInsertion(Level level, Entity drop, Operation<Boolean> original,
                                              @Local(argsOnly = true) ItemStack stack) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (FabricItemEventBindingsV2.deferPlayerTossInsertion(self, stack, drop, () -> {
            if (!FabricEntityEventBindings.captureSpawnedDrop(self, level, drop)) original.call(level, drop);
        })) return true;
        return FabricEntityEventBindings.captureSpawnedDrop(self, level, drop) || original.call(level, drop);
    }

    @Mixin(Inventory.class)
    public static abstract class InventoryDropAll {
        @Shadow
        @Final
        public Player player;

        @WrapOperation(method = "dropAll()V",
                at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
                require = 1, allow = 1)
        private boolean nekojs$captureInventoryDeathDrop(Level level, Entity drop, Operation<Boolean> original) {
            return FabricEntityEventBindings.captureSpawnedDrop(this.player, level, drop)
                    || original.call(level, drop);
        }
    }

    @Mixin(EntityEquipment.class)
    public static abstract class EquipmentDropAll {
        @WrapOperation(method = "dropAll(Lnet/minecraft/world/entity/LivingEntity;)V",
                at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
                require = 1, allow = 1)
        private boolean nekojs$captureEquipmentDeathDrop(Level level, Entity drop, Operation<Boolean> original,
                                                         @Local(argsOnly = true) LivingEntity dropper) {
            return FabricEntityEventBindings.captureSpawnedDrop(dropper, level, drop)
                    || original.call(level, drop);
        }
    }
}
