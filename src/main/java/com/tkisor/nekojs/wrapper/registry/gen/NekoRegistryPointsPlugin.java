package com.tkisor.nekojs.wrapper.registry.gen;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.core.plugin.EventsPoint;
import com.tkisor.nekojs.core.plugin.TypeDocsPoint;

import net.minecraft.core.registries.Registries;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;

/// Publishes [StartupEvents] and built-in registry builders. Both extension points
/// use Minecraft types and live in the version tree. `nekojs:registry_types` depends
/// on `nekojs:registry_infos` so registry metadata is available before type registration.
/// Only NeoForge exposes the fluid builder here.
@RegisterNekoJSPlugin
public final class NekoRegistryPointsPlugin
        implements NekoJSPlugin, NekoExtensionProvider,
        EventsPoint.Contributor, RegistryInfosPoint.Contributor, RegistryTypesPoint.Contributor, TypeDocsPoint.Contributor {

    private static NekoExtensionHandle<RegistryInfosPoint.RegistryInfos> infosHandle;
    private static NekoExtensionHandle<RegistryTypesPoint.RegistryTypes> typesHandle;

    @Override
    public void registerPluginExtensionPoints(NekoExtensionRegistry registry) {
        infosHandle = registry.register(RegistryInfosPoint.POINT);
        typesHandle = registry.register(RegistryTypesPoint.POINT);
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        registry.register(StartupEvents.GROUP);
    }

    @Override
    public void registerTypeDocs(TypeDocsRegister registry) {
        // Runtime factories and builder contracts also supply the event payload and both declaration backends.
        RegistryBuilderSurfaces.register(registry, registryInfos(), registryTypes());
    }

    @Override
    public void registerRegistryInfos(RegistryInfosPoint.RegistryInfosCollector collector) {
        collector.openStartupRegistry(Registries.BLOCK);
        collector.openStartupRegistry(Registries.CREATIVE_MODE_TAB);
        collector.openStartupRegistry(Registries.ENTITY_TYPE);
//? if neoforge {
        collector.openStartupRegistry(Registries.FLUID);
//?}
        collector.openStartupRegistry(Registries.ITEM);
        collector.openStartupRegistry(Registries.MOB_EFFECT);
        collector.openStartupRegistry(Registries.PARTICLE_TYPE);
        collector.openStartupRegistry(Registries.POTION);
        collector.openStartupRegistry(Registries.SOUND_EVENT);
        collector.openStartupRegistry(Registries.VILLAGER_TYPE);
    }

    @Override
    public void registerRegistryTypes(RegistryTypesPoint.RegistryTypesCollector collector) {
        // Register the builder class alongside its factory so the declaration contract can inspect it.
        collector.registerType(Registries.SOUND_EVENT, "basic", SoundEventBuilder.class, SoundEventBuilder::new);
        collector.setDefault(Registries.SOUND_EVENT, "basic");
        collector.registerType(Registries.MOB_EFFECT, "basic", MobEffectBuilder.class, MobEffectBuilder::new);
        collector.setDefault(Registries.MOB_EFFECT, "basic");
        collector.registerType(Registries.POTION, "basic", PotionBuilder.class, PotionBuilder::new);
        collector.setDefault(Registries.POTION, "basic");
        collector.registerType(Registries.VILLAGER_TYPE, "basic", VillagerTypeBuilder.class, VillagerTypeBuilder::new);
        collector.setDefault(Registries.VILLAGER_TYPE, "basic");
        collector.registerType(Registries.ITEM, "basic", ItemBuilder.class, ItemBuilder::new);
        collector.setDefault(Registries.ITEM, "basic");
        collector.registerType(Registries.BLOCK, "basic", BlockBuilder.class, BlockBuilder::new);
        collector.setDefault(Registries.BLOCK, "basic");
//? if neoforge {
        collector.registerType(Registries.FLUID, "basic", FluidBuilder.class, FluidBuilder::new);
        collector.setDefault(Registries.FLUID, "basic");
//?}
        collector.registerType(Registries.ENTITY_TYPE, "basic", EntityTypeBuilder.class, EntityTypeBuilder::new);
        collector.setDefault(Registries.ENTITY_TYPE, "basic");
        collector.registerType(Registries.ENCHANTMENT, "basic", EnchantmentBuilder.class, EnchantmentBuilder::new);
        collector.setDefault(Registries.ENCHANTMENT, "basic");
        collector.registerType(Registries.PARTICLE_TYPE, "basic", ParticleTypeBuilder.class, ParticleTypeBuilder::new);
        collector.setDefault(Registries.PARTICLE_TYPE, "basic");
        collector.registerType(Registries.CREATIVE_MODE_TAB, "basic", CreativeTabBuilder.class, CreativeTabBuilder::new);
        collector.setDefault(Registries.CREATIVE_MODE_TAB, "basic");
    }

    /** The metadata and explicit STARTUP catalog are available after bootstrap. */
    static RegistryInfosPoint.RegistryInfos registryInfos() {
        return requireResult(infosHandle, RegistryInfosPoint.ID);
    }

    /** The registry_types result. Available once bootstrap finishes; the adapter reads it when it builds
     * the script-facing events. */
    static RegistryTypesPoint.RegistryTypes registryTypes() {
        return requireResult(typesHandle, RegistryTypesPoint.ID);
    }

    private static <R> R requireResult(NekoExtensionHandle<R> handle, String pointId) {
        if (handle == null || !handle.isFinished()) {
            throw new IllegalStateException("extension point '" + pointId + "' has not finished yet (bootstrap incomplete)");
        }
        return handle.result();
    }
}
