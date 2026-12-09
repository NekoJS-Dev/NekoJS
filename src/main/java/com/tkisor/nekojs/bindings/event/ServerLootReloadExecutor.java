package com.tkisor.nekojs.bindings.event;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.loot.LootDataType;

import java.util.concurrent.Executor;

public record ServerLootReloadExecutor(Executor prepare, MinecraftServer owner) implements Executor {
    private static final ThreadLocal<MinecraftServer> ACTIVE_OWNER = new ThreadLocal<>();

    public static boolean isStableDispatch() {
        MinecraftServer server = ACTIVE_OWNER.get();
        return server != null && server.isSameThread();
    }

    public static Executor select(Executor prepare, Executor apply) {
        return apply instanceof MinecraftServer server && ServerEvents.hasStableLootTableLoadListeners()
                ? new ServerLootReloadExecutor(prepare, server) : prepare;
    }

    public static Executor forRegistry(Executor executor, LootDataType<?> dataType) {
        if (executor instanceof ServerLootReloadExecutor reload) {
            return dataType == LootDataType.TABLE ? reload::executeLootTask : reload.prepare;
        }
        return executor;
    }

    /// Selects the main-thread loot executor for `Registries.LOOT_TABLE` during MC 26.3+
    /// `RegistryDataLoader` reload tasks.
    public static Executor forRegistryKey(Executor executor, ResourceKey<? extends Registry<?>> registryKey) {
        if (executor instanceof ServerLootReloadExecutor reload) {
            return Registries.LOOT_TABLE.equals(registryKey) ? reload::executeLootTask : reload.prepare;
        }
        return executor;
    }

    private void executeLootTask(Runnable command) {
        owner.execute(() -> {
            MinecraftServer previous = ACTIVE_OWNER.get();
            ACTIVE_OWNER.set(owner);
            try {
                command.run();
            } finally {
                if (previous == null) ACTIVE_OWNER.remove();
                else ACTIVE_OWNER.set(previous);
            }
        });
    }

    @Override
    public void execute(Runnable command) {
        prepare.execute(command);
    }
}
