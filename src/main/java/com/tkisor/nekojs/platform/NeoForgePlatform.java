// 26.x implementation; version guards should no longer appear in this file. The 1.21.1
// implementation is the file of the same name under versions/1.21.1/src, so keep it in sync when
// changing behavior here.
//? if neoforge {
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import com.tkisor.nekojs.core.pack.LoadedModPackSource;
import com.tkisor.nekojs.mixinjs.MixinBootstrapGuard;
import java.io.IOException;
import java.net.URI;
import java.util.function.BiConsumer;

/** NeoForge implementation of {@link IPlatform} providing loader, registry, and environment services. */
public class NeoForgePlatform implements IPlatform {
    @Override
    public void visitLoadedPackRoots(BiConsumer<String, Path> visitor) {
        for (var mod : ModList.get().getMods()) {
            mod.getOwningFile().getFile().getContents()
                    .findFile("nekojs/packs/" + mod.getModId() + "/manifest.json")
                    .ifPresent(uri -> LoadedModPackSource.visitManifestUri(mod.getModId(), uri, visitor));
        }
    }
    @Override
    public void visitLoadedMixinPlans(BiConsumer<String, URI> visitor) {
        if (!isMixinJsEnabled()) return;
        for (var mod : ModList.get().getMods()) {
            mod.getOwningFile().getFile().getContents().findFile("META-INF/nekojs/mixin-plan.json")
                    .ifPresent(uri -> visitor.accept(mod.getModId(), uri));
        }
        String selected;
        try {
            selected = MixinLibrarySelection.selected(getGameDir());
        } catch (IOException invalidSelection) {
            throw new IllegalStateException("[NEKO-4090] Managed mixin selection could not be read", invalidSelection);
        }
        for (var library : FMLLoader.getCurrent().getLoadingModList().getGameLibraries()) {
            var contents = library.getContents();
            var manifest = contents.getManifest();
            if (manifest == null) continue;
            String managed = manifest.getMainAttributes().getValue("NekoJS-Mixin-Managed");
            if (managed != null && !managed.equals(selected)) continue;
            String owner = manifest.getMainAttributes().getValue("NekoJS-Mixin-Owner");
            if (owner != null) contents.findFile("META-INF/nekojs/mixin-plan.json")
                    .ifPresent(uri -> visitor.accept(owner, uri));
        }
    }
    private static final NbtBinaryCodec NBT_BINARY_CODEC = MinecraftNbtBinaryCodec.INSTANCE;

    @Override
    public boolean isClient() {
        return FMLLoader.getCurrent().getDist().isClient();
    }

    @Override
    public boolean isMixinJsEnabled() {
        return MixinBootstrapGuard.enabled();
    }

    @Override
    public boolean isDevelopment() {
        return !FMLLoader.getCurrent().isProduction();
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
                        // Build our own ModInfo implementation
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
        return NBT_BINARY_CODEC;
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
        // com.mojang: MC API signatures reference datafixers(Either)/brigadier/blaze3d/authlib heavily.
        // Without this package the probe emits imports referencing those types but no declarations,
        // leaving every one of them unresolved in the IDE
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
//?}
