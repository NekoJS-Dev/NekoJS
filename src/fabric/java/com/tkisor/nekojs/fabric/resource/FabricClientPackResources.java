package com.tkisor.nekojs.fabric.resource;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.fabric.FabricRegistryAdapter;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import com.tkisor.nekojs.wrapper.DataGeneratorJS;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;
import com.tkisor.nekojs.wrapper.registry.gen.BlockBuilder;
import com.tkisor.nekojs.wrapper.registry.gen.EntityTypeBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.PackType;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/// Refreshes native client resources after accepted remote bundles and local connection changes.
public final class FabricClientPackResources {
    private FabricClientPackResources() {}

    public static List<ScriptPack> packs() {
        boolean local = isLocalConnection(Minecraft.getInstance());
        return ScriptPackRegistry.get().allPacks().stream()
                .filter(pack -> pack.scope() != ScriptPackScope.WORLD || local).toList();
    }

    /// Returns a request hook; native reloads start on a later client tick, outside sync's latch.
    public static Runnable register(Supplier<NekoRuntimeRoot> rootSupplier) {
        return register(rootSupplier, Runnable::run);
    }

    /// Returns a request hook that wraps each programmatic `Minecraft#reloadResourcePacks()` call
    /// with `reloadPackWrapper` so callers that already reloaded `CLIENT` scripts avoid a redundant
    /// script reload while still regenerating assets and language files.
    public static Runnable register(Supplier<NekoRuntimeRoot> rootSupplier,
                                    Consumer<Runnable> reloadPackWrapper) {
        Consumer<Runnable> wrapper = reloadPackWrapper == null ? Runnable::run : reloadPackWrapper;
        var requested = new AtomicBoolean();
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (!handler.getConnection().isMemoryConnection()
                    || ScriptPackRegistry.get().worldPacks().isEmpty()) return;
            var root = rootSupplier.get();
            if (root != null) {
                try {
                    root.reload(ScriptType.CLIENT);
                } catch (Exception failure) {
                    NekoJS.LOGGER.error("[NEKO-1017] CLIENT reload after local world pack activation failed", failure);
                    root.errorTracker().recordCallbackError(ScriptType.CLIENT, "world_pack_login", failure);
                }
            }
            requested.set(true);
        });
        ClientTickEvents.END_CLIENT_TICK.register(new ClientTickEvents.EndTick() {
            private boolean local;
            private boolean reloading;

            @Override public void onEndTick(Minecraft client) {
                boolean connected = isLocalConnection(client) && !ScriptPackRegistry.get().worldPacks().isEmpty();
                if (local != connected) {
                    local = connected;
                    requested.set(true);
                }
                if (reloading || !requested.getAndSet(false)) return;
                // Completion may run on a worker. Publish all adapter state on the client thread.
                try {
                    if (canKeepEmptyPack(client)) return;
                    reloading = true;
                    wrapper.accept(() -> client.reloadResourcePacks().whenComplete((ignored, failure) -> client.execute(() -> {
                        reloading = false;
                        if (failure != null) reportReloadFailure(failure);
                    })));
                } catch (RuntimeException failure) {
                    reloading = false;
                    reportReloadFailure(failure);
                }
            }
        });
        return () -> requested.set(true);
    }

    private static boolean canKeepEmptyPack(Minecraft client) {
        if (!client.isGameLoadFinished()
                || !FabricDirectoryPackResources.stillEmpty(client.getResourceManager(), NekoJSPaths.get().root())) {
            return false;
        }
        ScriptPackRegistry.get().refreshLocalPacks();
        return noClientResources(packs(), NekoJSBasePluginManager.getPlugins());
    }

    static boolean noClientResources(List<ScriptPack> packs, List<NekoJSPlugin> plugins) {
        String assets = PackType.CLIENT_RESOURCES.getDirectory();
        return packs.stream().allMatch(pack -> pack.scope() == ScriptPackScope.MOD
                        || Files.notExists(pack.root().resolve(assets)))
                && !FabricClientEventBindings.GENERATE_ASSETS.hasListeners()
                && !FabricClientEventBindings.LANG.hasListeners()
                && FabricRegistryAdapter.runtime().itemAssetDefinitions().isEmpty()
                && BlockBuilder.RENDER_TYPES.isEmpty() && EntityTypeBuilder.registeredSpawnEggs().isEmpty()
                && plugins.stream().allMatch(FabricClientPackResources::defaultHooks);
    }

    /// Even a script-only pack can change a plugin's output. Only the API defaults are known no-ops.
    private static boolean defaultHooks(NekoJSPlugin plugin) {
        Class<?> type = plugin.getClass();
        try {
            return type.getMethod("generateAssets", DataGeneratorJS.class).getDeclaringClass() == NekoJSPlugin.class
                    && type.getMethod("generateLang", LangGeneratorJS.class).getDeclaringClass() == NekoJSPlugin.class
                    && type.getMethod("generatedLangs").getDeclaringClass() == NekoJSPlugin.class;
        } catch (NoSuchMethodException | SecurityException | LinkageError unknown) {
            return false;
        }
    }

    private static boolean isLocalConnection(Minecraft client) {
        return client.getConnection() != null && client.getConnection().getConnection().isMemoryConnection();
    }

    private static void reportReloadFailure(Throwable failure) {
        NekoJS.LOGGER.error("[NEKO-6011] Directory pack resource reload failed; inspect native resource recovery", failure);
    }
}
