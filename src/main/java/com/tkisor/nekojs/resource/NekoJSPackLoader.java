//? if neoforge {
package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
//? if >=26.3 {
/*import net.minecraft.server.packs.PackMetadataResources;
*///?}
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.jspecify.annotations.NonNull;

import java.util.Optional;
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
        if (event.getPackType() == PackType.CLIENT_RESOURCES
                || event.getPackType() == PackType.SERVER_DATA) {

            event.addRepositorySource(consumer -> {

                Pack pack = Pack.readMetaAndCreate(
                        new PackLocationInfo(
                                NekoJS.MODID,
                                Component.literal("NekoJS"),
                                NekoJSPackSource.PACK_SOURCE_NEKO,
                                Optional.empty()
                        ),
                        new Pack.ResourcesSupplier() {
//? if >=26.3 {
/*                            @Override
                            public @NonNull PackMetadataResources openMetadata(PackLocationInfo location) {
                                return new NekoJSPathPackResources(location.id(), NekoJSPaths.get().root(), event.getPackType());
                            }

                            @Override
                            public @NonNull Stream<PackResources> openResources(@NonNull PackLocationInfo location, Pack.@NonNull Metadata metadata) {
                                prepareItemAssets(event.getPackType());
                                return Stream.of(new NekoJSPathPackResources(location.id(), NekoJSPaths.get().root(), event.getPackType()));
                            }
*///?} else {
                            @Override
                            public @NonNull PackResources openPrimary(PackLocationInfo location) {
                                return new NekoJSPathPackResources(location.id(), NekoJSPaths.get().root(), event.getPackType());
                            }

                            @Override
                            public @NonNull PackResources openFull(@NonNull PackLocationInfo location, Pack.@NonNull Metadata metadata) {
                                prepareItemAssets(event.getPackType());
                                return openPrimary(location);
                            }
//?}
                        },
                        event.getPackType(),
                        new PackSelectionConfig(
                                true,
                                Pack.Position.TOP,
                                false
                        )
                );

                if (pack != null) {
                    consumer.accept(pack);
                }
            });
        }
    }
}
//?}
