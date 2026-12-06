package com.tkisor.nekojs.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.tkisor.nekojs.bindings.event.ServerLootReloadExecutor;
import net.minecraft.server.ReloadableServerRegistries;
import net.minecraft.world.level.storage.loot.LootDataType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
//? if fabric {
/*import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?}
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.concurrent.Executor;

@Mixin(ReloadableServerRegistries.class)
public abstract class ServerLootReloadRegistryMixin {
    @ModifyArg(method = {"scheduleElementParse", "scheduleRegistryLoad"}, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"),
            index = 1, require = 1, allow = 1)
    private static Executor nekojs$selectLootExecutor(Executor prepare, @Local(argsOnly = true) LootDataType<?> type) {
        return ServerLootReloadExecutor.forRegistry(prepare, type);
    }

//? if fabric {
    /*@Inject(method = "lambda$scheduleRegistryLoad$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/packs/resources/SimpleJsonResourceReloadListener;scanDirectory(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/resources/ResourceKey;Lcom/mojang/serialization/DynamicOps;Lcom/mojang/serialization/Codec;Ljava/util/Map;)V",
            shift = At.Shift.AFTER), require = 1, allow = 1)
    @SuppressWarnings("unchecked")
    private static <T extends net.minecraft.world.level.storage.loot.Validatable> void nekojs$injectCreatedLootTables(
            LootDataType<T> lootDataType,
            net.minecraft.server.packs.resources.ResourceManager resourceManager,
            net.minecraft.resources.RegistryOps<com.google.gson.JsonElement> registryOps,
            CallbackInfoReturnable<net.minecraft.core.WritableRegistry<?>> cir,
            @Local java.util.Map<net.minecraft.resources.Identifier, T> elements) {
        if (lootDataType == LootDataType.TABLE) {
            com.tkisor.nekojs.wrapper.event.server.LootTableEventJS.injectPendingCreatedTables(
                    (java.util.Map<net.minecraft.resources.Identifier, net.minecraft.world.level.storage.loot.LootTable>) elements,
                    registryOps);
        }
    }
*///?}
}
