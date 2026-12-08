// 1.21.1 implementation, paired with the same-named 26.x file under the version tree src/. Its
// content is that file as evaluated at this node. Keep this file in sync when the 26.x side changes.
package com.tkisor.nekojs.platform;

import com.tkisor.nekojs.api.nbt.NbtBinaryCodec;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldKind;
import com.tkisor.nekojs.api.registry.RegistryQueryService;
import com.tkisor.nekojs.api.registry.NeoForgeRegistryQueryService;
import com.tkisor.nekojs.platform.nbt.MinecraftNbtBinaryCodec;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.tkisor.nekojs.mixinjs.MixinBootstrapGuard;
import java.net.URI;
import java.nio.file.Files;
import java.util.function.BiConsumer;

/** NeoForge 1.21.1 {@link IPlatform} implementation backed by FML and NeoForge APIs. */
public class NeoForgePlatform implements IPlatform {
    @Override
    public Map<String, Path> loadedPackRoots() {
        Map<String, Path> roots = new LinkedHashMap<>();
        for (var mod : ModList.get().getMods()) {
            Path root = mod.getOwningFile().getFile().findResource("nekojs", "packs");
            if (Files.isDirectory(root)) roots.put(mod.getModId(), root);
        }
        return Map.copyOf(roots);
    }

    @Override
    public void visitLoadedMixinPlans(BiConsumer<String, URI> visitor) {
        if (!isMixinJsEnabled()) return;
        for (var mod : ModList.get().getMods()) {
            Path plan = mod.getOwningFile().getFile().findResource("META-INF", "nekojs", "mixin-plan.json");
            if (Files.isRegularFile(plan)) visitor.accept(mod.getModId(), plan.toUri());
        }
    }

    @Override
    public boolean isClient() {
        return FMLLoader.getDist().isClient();
    }

    @Override
    public boolean isMixinJsEnabled() {
        return MixinBootstrapGuard.enabled();
    }

    @Override
    public boolean isDevelopment() {
        return !FMLLoader.isProduction();
    }

    @Override
    public String getMcVersion() {
        return ModList.get()
                .getModContainerById("minecraft")
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("unknown");
    }

    @Override
    public Path getGameDir() {
        return FMLPaths.GAMEDIR.get().normalize().toAbsolutePath();
    }

    private volatile Map<String, IModInfo> modCache;
    @Override
    public Map<String, IModInfo> getMods() {
        Map<String, IModInfo> cache = modCache;
        if (cache == null) {
            synchronized (this) {
                cache = modCache;
                if (cache == null) {
                    cache = new ConcurrentHashMap<>();
                    for (var mod : ModList.get().getMods()) {
                        String id = mod.getModId();
                        // Builds our own ModInfo implementation.
                        IModInfo info = new ModInfo(
                                id,
                                mod.getDisplayName(),
                                mod.getVersion().toString()
                        );
                        cache.put(id, info);
                    }
                    modCache = cache;
                }
            }
        }
        return cache;
    }

    @Override
    public IModInfo getInfo(String modID) {
        return getMods().computeIfAbsent(modID, ModInfo::new);
    }

    @Override
    public Set<PlatformCapability> capabilities() {
        return Set.of(
                PlatformCapability.RECIPE_HOT_RELOAD,
                PlatformCapability.RECIPE_SCHEMA_AWARE,
                PlatformCapability.NETWORK_CUSTOM_CHANNEL,
                PlatformCapability.NBT_BINARY_IO,
                PlatformCapability.RESOURCE_PACKS,
                PlatformCapability.CLIENT_SCREENS,
                PlatformCapability.CLIENT_KEYBINDS,
                PlatformCapability.CLIENT_RENDERERS,
                PlatformCapability.TAGS,
                PlatformCapability.RECIPE_VIEWER,
                PlatformCapability.CAPABILITIES
        );
    }

    @Override
    public NbtBinaryCodec nbtBinaryCodec() {
        return MinecraftNbtBinaryCodec.INSTANCE;
    }

    @Override
    public RegistryQueryService registryQueryService() {
        return NeoForgeRegistryQueryService.INSTANCE;
    }

    @Override
    public String getLoaderId() {
        return "neoforge";
    }

    @Override
    public String getLoaderVersion() {
        IModInfo neoforge = getMods().get("neoforge");
        return neoforge != null ? neoforge.getVersion() : "0.0.0";
    }

    @Override
    public List<String> defaultScanPackages() {
        // com.mojang: Minecraft API signatures reference datafixers (Either), brigadier, blaze3d and authlib
        // heavily. Without it the probe emits imports for those types but no declarations, leaving them
        // unresolved in the IDE.
        return List.of("net.minecraft", "net.neoforged", "com.mojang");
    }

    @Override
    public String recipeFieldKindPackage(RecipeFieldKind kind) {
        if (kind == null) return null;
        return switch (kind) {
            case FLUID_STACK -> "net.neoforged.neoforge.fluids";
            case FLUID_INGREDIENT, SIZED_FLUID_INGREDIENT -> "net.neoforged.neoforge.fluids.crafting";
            default -> IPlatform.super.recipeFieldKindPackage(kind);
        };
    }
}
