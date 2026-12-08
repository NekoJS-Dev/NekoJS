package com.tkisor.nekojs.platform;

import com.tkisor.nekojs.api.nbt.NbtBinaryCodec;
import com.tkisor.nekojs.api.registry.MinecraftRegistryQueryService;
import com.tkisor.nekojs.api.registry.RegistryQueryService;
import com.tkisor.nekojs.platform.nbt.MinecraftNbtBinaryCodec;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import com.tkisor.nekojs.mixinjs.MixinBootstrapGuard;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.jar.Manifest;

/**
 * Fabric-side {@link IPlatform} implementation.
 *
 * <p>It maps one to one onto {@code NeoForgePlatform} on the NeoForge side, with Fabric Loader as
 * the data source:
 * <ul>
 *   <li>{@code FMLLoader.getCurrent().getDist()} → {@link FabricLoader#getEnvironmentType()}</li>
 *   <li>{@code FMLLoader#isProduction} → {@link FabricLoader#isDevelopmentEnvironment()}</li>
 *   <li>{@code ModList.get().getMods()} → {@link FabricLoader#getAllMods()}</li>
 *   <li>{@code FMLPaths.GAMEDIR} → {@link FabricLoader#getGameDir()}</li>
 * </ul>
 *
 * <p>The recipe schema capability covers data-driven recipe type definitions on Fabric.
 */
public final class FabricPlatform implements IPlatform {
    @Override
    public Map<String, Path> loadedPackRoots() {
        Map<String, Path> roots = new LinkedHashMap<>();
        for (var mod : FabricLoader.getInstance().getAllMods()) {
            mod.findPath("nekojs/packs").filter(Files::isDirectory)
                    .ifPresent(root -> roots.put(mod.getMetadata().getId(), root));
        }
        return Map.copyOf(roots);
    }

    @Override
    public void visitLoadedMixinPlans(BiConsumer<String, URI> visitor) {
        if (!isMixinJsEnabled()) return;
        String selected;
        try {
            selected = MixinLibrarySelection.selected(getGameDir());
        } catch (IOException invalidSelection) {
            throw new IllegalStateException("[NEKO-4090] Managed mixin selection could not be read", invalidSelection);
        }
        for (var mod : FabricLoader.getInstance().getAllMods()) {
            var plan = mod.findPath("META-INF/nekojs/mixin-plan.json");
            if (plan.isEmpty()) continue;
            if (!shouldAdmitMixinPlan(mod.findPath("META-INF/MANIFEST.MF"), selected)) continue;
            visitor.accept(mod.getMetadata().getId(), plan.get().toUri());
        }
    }

    /// Filters out unselected managed Fabric carrier jars (`NekoJS-Mixin-Managed != selected`) so
    /// stale auto-generated archives left in `mods/` are never mistaken for manual carrier mods.
    static boolean shouldAdmitMixinPlan(Optional<Path> manifestPath, String selected) {
        if (manifestPath.isEmpty()) return true;
        try (var input = Files.newInputStream(manifestPath.get())) {
            var manifest = new Manifest(input);
            String managed = manifest.getMainAttributes().getValue("NekoJS-Mixin-Managed");
            return managed == null || managed.equals(selected);
        } catch (IOException failure) {
            throw new IllegalStateException("[NEKO-4090] Managed mixin manifest could not be read", failure);
        }
    }

    private volatile Map<String, IModInfo> modCache;

    @Override
    public boolean isClient() {
        return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
    }

    @Override
    public boolean isMixinJsEnabled() {
        return MixinBootstrapGuard.enabled();
    }

    @Override
    public boolean isDevelopment() {
        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }

    @Override
    public String getMcVersion() {
        return FabricLoader.getInstance()
                .getModContainer("minecraft")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    @Override
    public Path getGameDir() {
        return FabricLoader.getInstance().getGameDir().normalize().toAbsolutePath();
    }

    @Override
    public Map<String, IModInfo> getMods() {
        Map<String, IModInfo> cache = modCache;
        if (cache == null) {
            synchronized (this) {
                cache = modCache;
                if (cache == null) {
                    Map<String, IModInfo> built = new LinkedHashMap<>();
                    for (var mod : FabricLoader.getInstance().getAllMods()) {
                        var metadata = mod.getMetadata();
                        built.put(
                                metadata.getId(),
                                new FabricModInfo(metadata.getId(), metadata.getName(), metadata.getVersion().getFriendlyString()));
                    }
                    cache = Map.copyOf(built);
                    modCache = cache;
                }
            }
        }
        return cache;
    }

    @Override
    public IModInfo getInfo(String modID) {
        IModInfo info = getMods().get(modID);
        return info != null ? info : new FabricModInfo(modID, modID, "unknown");
    }

    @Override
    public Set<PlatformCapability> capabilities() {
        return Set.of(
                PlatformCapability.TAGS,
                PlatformCapability.RESOURCE_PACKS,
                PlatformCapability.CLIENT_SCREENS,
                PlatformCapability.CLIENT_KEYBINDS,
                PlatformCapability.CLIENT_RENDERERS,
                PlatformCapability.RECIPE_HOT_RELOAD,
                PlatformCapability.RECIPE_SCHEMA_AWARE,
                PlatformCapability.NETWORK_CUSTOM_CHANNEL,
                PlatformCapability.NBT_BINARY_IO,
                PlatformCapability.CAPABILITIES
        );
    }

    @Override
    public NbtBinaryCodec nbtBinaryCodec() {
        return MinecraftNbtBinaryCodec.INSTANCE;
    }

    @Override
    public RegistryQueryService registryQueryService() {
        return MinecraftRegistryQueryService.INSTANCE;
    }

    @Override
    public String getLoaderId() {
        return "fabric";
    }

    @Override
    public String getLoaderVersion() {
        return FabricLoader.getInstance()
                .getModContainer("fabricloader")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    @Override
    public List<String> defaultScanPackages() {
        return List.of("net.minecraft", "net.fabricmc", "com.mojang");
    }
}
