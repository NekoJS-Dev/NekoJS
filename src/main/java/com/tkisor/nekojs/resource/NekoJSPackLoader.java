//? if neoforge {
package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.pack.PackDependencyPlan;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
//? if >=26.3 {
/*import net.minecraft.server.packs.PackMetadataResources;
*///?}
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.world.flag.FeatureFlagSet;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.jspecify.annotations.NonNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
//? if >=26.3 {
/*import java.util.stream.Stream;
*///?}
import com.tkisor.nekojs.listener.RegistryEventAdapter;
import com.tkisor.nekojs.wrapper.RegisteredItemAssets;

@EventBusSubscriber(modid = NekoJS.MODID
//? if <26 {
        /*, bus = EventBusSubscriber.Bus.MOD
*///?}
)
public class NekoJSPackLoader {
    private static volatile Runnable clientOpenFullHook = () -> {};
    private static volatile BooleanSupplier localWorld = () -> false;

    public static void setLocalWorldCheck(BooleanSupplier check) {
        localWorld = check;
    }

    public static void setClientOpenFullHook(Runnable generate) {
        clientOpenFullHook = generate;
    }

    /// One supplier represents one repository scan. Metadata probes and repeated full opens
    /// must not replay scripts before the resource manager enumerates namespaces.
    static Runnable prepareOnce(PackType type, Runnable generate) {
        if (type != PackType.CLIENT_RESOURCES) return () -> {};
        var prepared = new AtomicBoolean();
        return () -> {
            if (prepared.compareAndSet(false, true)) {
                prepareItemAssets(type);
                generate.run();
            }
        };
    }


    /** Runs before resource enumeration and model parsing, including the initial load. */
    public static void prepareItemAssets(PackType type) {
        if (type != PackType.CLIENT_RESOURCES) return;
        var runtime = RegistryEventAdapter.runtime();
        if (!runtime.itemRegistrationComplete()) return;
        new RegisteredItemAssets().generate(
                NekoJSPaths.get().assets(), runtime.itemAssetDefinitions(),
                NekoJSPathPackResources.usesClientItemDefinitions(), NekoJS.LOGGER::warn);
    }

    @SubscribeEvent
    public static void onAddPackFinders(AddPackFindersEvent event) {
        PackType type = event.getPackType();
        if (type != PackType.CLIENT_RESOURCES && type != PackType.SERVER_DATA) return;
        event.addRepositorySource(consumer -> {
            var parent = directoryPack(NekoJS.MODID, "NekoJS", NekoJSPaths.get().root(), type,
                    prepareOnce(type, clientOpenFullHook));
            var registry = ScriptPackRegistry.get();
            registry.refreshLocalPacks();
            boolean includeWorld = type == PackType.SERVER_DATA || localWorld.getAsBoolean();
            var sources = registry.allPacks().stream()
                    .filter(pack -> includeWorld || pack.scope() != ScriptPackScope.WORLD).toList();
            var children = new ArrayList<Pack>();
            for (var source : ScriptPackResources.select(sources, type, PackDependencyPlan.Environment.current())) {
                var child = directoryPack("nekojs/" + source.selector(), source.name(), source.root(), type, () -> {});
                children.add(child.hidden());
            }
            consumer.accept(parent.withChildren(children));
        });
    }

    /// Directory layers always use this runtime's format. Supply synthetic metadata directly
    /// so repository discovery never parses text components or initializes game registries.
    static Pack directoryPack(String id, String title, Path directory, PackType type, Runnable prepare) {
        return new Pack(
                new PackLocationInfo(id, Component.literal(title), NekoJSPackSource.PACK_SOURCE_NEKO, Optional.empty()),
                new Pack.ResourcesSupplier() {
//? if >=26.3 {
/*                    @Override
                    public @NonNull PackMetadataResources openMetadata(PackLocationInfo location) {
                        return new NekoJSPathPackResources(location.id(), directory, type);
                    }

                    @Override
                    public @NonNull Stream<PackResources> openResources(@NonNull PackLocationInfo location, Pack.@NonNull Metadata metadata) {
                        prepare.run();
                        return Stream.of(new NekoJSPathPackResources(location.id(), directory, type));
                    }
*///?} else {
                    @Override
                    public @NonNull PackResources openPrimary(PackLocationInfo location) {
                        return new NekoJSPathPackResources(location.id(), directory, type);
                    }

                    @Override
                    public @NonNull PackResources openFull(@NonNull PackLocationInfo location, Pack.@NonNull Metadata metadata) {
                        prepare.run();
                        return openPrimary(location);
                    }
//?}
                }, new Pack.Metadata(Component.literal(title), PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of(), false),
                new PackSelectionConfig(true, Pack.Position.TOP, false));
    }
}
//?}
