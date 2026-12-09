package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings.LootTableCancellation;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.WritableRegistry;
import net.minecraft.resources.RegistryLoadTask;
import net.minecraft.resources.ResourceKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/// Fabric 26.3 hook omitting cancelled loot table entries during [RegistryLoadTask#registerElements].
@Mixin(RegistryLoadTask.class)
public abstract class MixinOmittedLootTableRegistration {
    @WrapOperation(
            method = "lambda$registerElements$1(Lnet/minecraft/resources/RegistryLoadTask$PendingRegistration;Ljava/lang/Object;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/core/WritableRegistry;register(Lnet/minecraft/resources/ResourceKey;Ljava/lang/Object;Lnet/minecraft/core/RegistrationInfo;)Lnet/minecraft/core/Holder$Reference;"
            ),
            require = 1,
            allow = 1
    )
    private <T> Holder.Reference<T> nekojs$omitCancelledLootTable(
            WritableRegistry<T> registry, ResourceKey<T> key, T value, RegistrationInfo info,
            Operation<Holder.Reference<T>> original) {
        if (LootTableCancellation.isOmitted(value)) {
            return null;
        }
        return original.call(registry, key, value, info);
    }
}
