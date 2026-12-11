package com.tkisor.nekojs.mixin;

//? if >=26.3 {
/*import com.tkisor.nekojs.bindings.event.ServerLootReloadExecutor;
import net.minecraft.core.Registry;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.RegistryLoadTask;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceManagerRegistryLoadTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
//? if fabric {
//import com.google.gson.JsonElement;
//import com.mojang.serialization.JsonOps;
//import com.mojang.serialization.Lifecycle;
//import com.tkisor.nekojs.wrapper.event.server.LootTableEventJS;
//import net.minecraft.core.RegistrationInfo;
//import net.minecraft.core.registries.Registries;
//import net.minecraft.resources.Identifier;
//import net.minecraft.resources.RegistryOps;
//import net.minecraft.world.level.storage.loot.LootTable;
//import org.spongepowered.asm.mixin.Unique;
//import org.spongepowered.asm.mixin.injection.Inject;
//import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//import java.util.LinkedHashMap;
//import java.util.Map;
//import java.util.Optional;
//?}
import java.util.concurrent.Executor;

@Mixin(ResourceManagerRegistryLoadTask.class)
public abstract class ServerLootReloadRegistryMixin<T> extends RegistryLoadTask<T> {
    protected ServerLootReloadRegistryMixin(RegistryDataLoader.RegistryData<T> data,
                                            com.mojang.serialization.Lifecycle lifecycle,
                                            java.util.Map<ResourceKey<?>, Exception> loadingErrors) {
        super(data, lifecycle, loadingErrors);
    }

//? if >=26.4 {
//    @ModifyVariable(
//            method = "load(Lnet/minecraft/core/HolderGetter$Provider;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
//            at = @At("HEAD"),
//            argsOnly = true
//    )
//?} else {
    @ModifyVariable(
            method = "load(Lnet/minecraft/resources/RegistryOps$RegistryInfoLookup;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"),
            argsOnly = true
    )
//?}
    private Executor nekojs$selectLootExecutor(Executor executor) {
        return ServerLootReloadExecutor.forRegistryKey(executor, this.registryKey());
    }

//? if fabric && >=26.4 {
//    @Unique
//    private net.minecraft.core.HolderGetter.Provider nekojs$infoLookup;
//
//    @Inject(
//            method = "load(Lnet/minecraft/core/HolderGetter$Provider;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
//            at = @At("HEAD")
//    )
//    private void nekojs$captureInfoLookup(net.minecraft.core.HolderGetter.Provider context, Executor executor,
//                                          CallbackInfoReturnable<?> cir) {
//        this.nekojs$infoLookup = context;
//    }
//?}
//? if fabric && <26.4 {
//    @Unique
//    private RegistryOps.RegistryInfoLookup nekojs$infoLookup;
//
//    @Inject(
//            method = "load(Lnet/minecraft/resources/RegistryOps$RegistryInfoLookup;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
//            at = @At("HEAD")
//    )
//    private void nekojs$captureInfoLookup(RegistryOps.RegistryInfoLookup context, Executor executor,
//                                          CallbackInfoReturnable<?> cir) {
//        this.nekojs$infoLookup = context;
//    }
//?}
//? if fabric {
//
//    @Inject(
//            method = "lambda$load$3(Ljava/util/Map;)V",
//            at = @At(
//                    value = "INVOKE",
//                    target = "Lnet/minecraft/resources/ResourceManagerRegistryLoadTask;registerElements(Ljava/util/stream/Stream;)V",
//                    shift = At.Shift.AFTER
//            ),
//            require = 1,
//            allow = 1
//    )
//    @SuppressWarnings("unchecked")
//    private void nekojs$injectCreatedLootTables(Map<Identifier, ?> loadedEntries, CallbackInfo ci) {
//        if (!Registries.LOOT_TABLE.equals(this.registryKey()) || this.nekojs$infoLookup == null) {
//            return;
//        }
//        Map<Identifier, LootTable> existing = new LinkedHashMap<>();
//        Registry<LootTable> lootRegistry = (Registry<LootTable>) this.readOnlyRegistry();
//        for (var entry : lootRegistry.entrySet()) {
//            existing.put(entry.getKey().identifier(), entry.getValue());
//        }
//        Map<Identifier, LootTable> combined = new LinkedHashMap<>(existing);
//        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, this.nekojs$infoLookup);
//        int injected = LootTableEventJS.injectPendingCreatedTables(combined, ops);
//        if (injected > 0 && lootRegistry instanceof net.minecraft.core.WritableRegistry<LootTable> writable) {
//            RegistrationInfo info = new RegistrationInfo(Optional.empty(), Lifecycle.experimental());
//            for (var entry : combined.entrySet()) {
//                if (!existing.containsKey(entry.getKey())) {
//                    writable.register(ResourceKey.create(Registries.LOOT_TABLE, entry.getKey()), entry.getValue(), info);
//                }
//            }
//        }
//    }
//?}
}
*///?} else {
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
//?}
