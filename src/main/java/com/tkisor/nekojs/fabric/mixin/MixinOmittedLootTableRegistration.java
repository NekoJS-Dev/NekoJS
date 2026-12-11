//? if fabric {
/*package com.tkisor.nekojs.fabric.mixin;

//? if >=26.3 {
//import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
//import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//import com.tkisor.nekojs.fabric.event.FabricServerEventBindings.LootTableCancellation;
//import net.minecraft.core.Holder;
//import net.minecraft.core.RegistrationInfo;
//import net.minecraft.core.WritableRegistry;
//import net.minecraft.resources.RegistryLoadTask;
//import net.minecraft.resources.ResourceKey;
//import org.spongepowered.asm.mixin.Mixin;
//import org.spongepowered.asm.mixin.injection.At;
//?} else {
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings.LootTableCancellation;
import net.minecraft.core.WritableRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.server.ReloadableServerRegistries;
import net.minecraft.world.level.storage.loot.LootDataType;
import net.minecraft.world.level.storage.loot.Validatable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//?}

/// Fabric hook omitting cancelled loot table entries during reloadable registry registration.
//? if >=26.3 {
//@Mixin(RegistryLoadTask.class)
//public abstract class MixinOmittedLootTableRegistration {
//    @WrapOperation(
//            method = "lambda$registerElements$1(Lnet/minecraft/resources/RegistryLoadTask$PendingRegistration;Ljava/lang/Object;)V",
//            at = @At(
//                    value = "INVOKE",
//                    target = "Lnet/minecraft/core/WritableRegistry;register(Lnet/minecraft/resources/ResourceKey;Ljava/lang/Object;Lnet/minecraft/core/RegistrationInfo;)Lnet/minecraft/core/Holder$Reference;"
//            ),
//            require = 1,
//            allow = 1
//    )
//    private <T> Holder.Reference<T> nekojs$omitCancelledLootTable(
//            WritableRegistry<T> registry, ResourceKey<T> key, T value, RegistrationInfo info,
//            Operation<Holder.Reference<T>> original) {
//        if (LootTableCancellation.isOmitted(value)) {
//            return null;
//        }
//        return original.call(registry, key, value, info);
//    }
//}
//?} else {
@Mixin(ReloadableServerRegistries.class)
public abstract class MixinOmittedLootTableRegistration {
    @Inject(method = "lambda$scheduleRegistryLoad$1(Lnet/minecraft/core/WritableRegistry;Lnet/minecraft/world/level/storage/loot/LootDataType;Lnet/minecraft/resources/Identifier;Lnet/minecraft/world/level/storage/loot/Validatable;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private static void nekojs$omitCancelledLootTable(WritableRegistry<?> registry, LootDataType<?> dataType,
                                                      Identifier id, Validatable value, CallbackInfo ci) {
        if (LootTableCancellation.isOmitted(value)) ci.cancel();
    }
}
//?}
*///?}
