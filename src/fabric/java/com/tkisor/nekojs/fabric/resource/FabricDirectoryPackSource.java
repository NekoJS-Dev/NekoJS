package com.tkisor.nekojs.fabric.resource;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.core.pack.PackDependencyPlan;
import com.tkisor.nekojs.fabric.FabricRegistryAdapter;
import com.tkisor.nekojs.resource.NekoJSPackSource;
import com.tkisor.nekojs.resource.NekoJSPathPackResources;
import com.tkisor.nekojs.wrapper.RegisteredItemAssets;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.RepositorySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/// Repository-owned directory discovery; enumerating a save never activates its script session.
///
/// This class runs on both dedicated servers and clients, so it must never statically reference
/// client-only Minecraft classes. Client-only resource generation hooks are installed through
/// [#setClientOpenFullHook(Runnable)] by the client entrypoint.
public final class FabricDirectoryPackSource implements RepositorySource {
    // Fabric's native mod pack already owns "nekojs"; directory content must have its own id.
    public static final String PACK_ID = "nekojs:directory";
    private static final Runnable NOOP = () -> {};
    private static volatile Runnable clientOpenFullHook = NOOP;

    private final PackType type;
    private final Path world;

    public FabricDirectoryPackSource(PackType type, Path world) {
        this.type = type;
        this.world = world;
    }

    /// Installs the client-only callback invoked by `openFull` for `PackType.CLIENT_RESOURCES`
    /// right after item assets are prepared and before resources are enumerated. Passing `null`
    /// resets the hook to a no-op.
    public static void setClientOpenFullHook(Runnable hook) {
        clientOpenFullHook = hook == null ? NOOP : hook;
    }

    @Override
    public void loadPacks(Consumer<Pack> output) {
        ensureGeneratedDirectory(NekoJSPaths.get().root(), type);
        List<Path> roots = roots();
        Pack pack = Pack.readMetaAndCreate(
                new PackLocationInfo(PACK_ID, Component.literal("NekoJS"),
                        NekoJSPackSource.PACK_SOURCE_NEKO, Optional.empty()),
                new Pack.ResourcesSupplier() {
                    @Override public PackResources openPrimary(PackLocationInfo location) {
                        return new FabricDirectoryPackResources(location.id(), type, roots);
                    }

                    @Override public PackResources openFull(PackLocationInfo location, Pack.Metadata metadata) {
                        ensureGeneratedDirectory(NekoJSPaths.get().root(), type);
                        if (type == PackType.CLIENT_RESOURCES) {
                            // Native registration must succeed before any generated item assets are published.
                            prepareItemAssets();
                            clientOpenFullHook.run();
                        }
                        return openPrimary(location);
                    }
                }, type, new PackSelectionConfig(true, Pack.Position.TOP, false));
        if (pack != null) output.accept(pack);
    }

    /// Ensures the generated pack directory (`data` or `assets`) exists under the base NekoJS root
    /// so files published into it are immediately visible in the same reload.
    static Path ensureGeneratedDirectory(Path baseRoot, PackType type) {
        Path generatedDir = baseRoot.resolve(type.getDirectory());
        try {
            Files.createDirectories(generatedDir);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create NekoJS generated pack directory: " + generatedDir, e);
        }
        return generatedDir;
    }

    private List<Path> roots() {
        ScriptPackRegistry registry;
        if (type == PackType.SERVER_DATA) {
            // A repository can outlive a preview and can precede the MinecraftServer instance.
            registry = new ScriptPackRegistry();
            registry.refreshGlobalPacks(NekoJSPaths.get().packsRoot());
            registry.activateWorldPacks(world);
        } else {
            registry = ScriptPackRegistry.get();
            registry.refreshLocalPacks();
        }
        List<ScriptPack> packs;
        if (type == PackType.CLIENT_RESOURCES) {
            packs = FabricClientPackResources.packs();
        } else {
            packs = new ArrayList<>(registry.allPacks());
            // Native MOD resources are not mounted again, but can satisfy declared dependencies.
            ScriptPackRegistry.get().allPacks().stream().filter(pack -> pack.scope() == ScriptPackScope.MOD)
                    .forEach(packs::add);
        }
        return roots(NekoJSPaths.get().root(), packs, type, PackDependencyPlan.Environment.current());
    }

    /** Registry order is GLOBAL, MOD, WORLD, SERVER_CACHE; MOD uses the loader's native pack. */
    public static List<Path> roots(Path root, List<ScriptPack> packs, PackType type,
                                   PackDependencyPlan.Environment environment) {
        var roots = new ArrayList<Path>();
        roots.add(root);
        var blocked = PackDependencyPlan.resolve(packs, environment).blocked();
        for (var pack : packs) {
            if (blocked.containsKey(pack.selector()) || pack.scope() == ScriptPackScope.MOD) continue;
            if (type == PackType.SERVER_DATA && pack.scope() == ScriptPackScope.SERVER_CACHE) continue;
            if (Files.isDirectory(pack.root().resolve(type.getDirectory()))) roots.add(pack.root());
        }
        return List.copyOf(roots);
    }

    /** Called by openFull before the initial client resource enumeration, and again on F3+T. */
    public static void prepareItemAssets() {
        var runtime = FabricRegistryAdapter.runtime();
        if (!runtime.itemRegistrationComplete()) return;
        new RegisteredItemAssets().generate(NekoJSPaths.get().assets(), runtime.itemAssetDefinitions(),
                NekoJSPathPackResources.usesClientItemDefinitions(), NekoJS.LOGGER::warn);
    }
}
