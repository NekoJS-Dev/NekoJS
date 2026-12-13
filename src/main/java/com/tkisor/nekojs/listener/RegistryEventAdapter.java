//? if neoforge {
//~ mc_legacy_api
package com.tkisor.nekojs.listener;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.wrapper.registry.gen.EntityTypeBuilder;
import com.tkisor.nekojs.wrapper.registry.gen.ItemBuilder;
import com.tkisor.nekojs.wrapper.registry.gen.StartupRegistryRuntime;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.function.Supplier;
import com.tkisor.nekojs.platform.Platform;
import net.minecraft.world.item.ItemStack;

/// Drains [StartupRegistryRuntime] suppliers during each NeoForge [RegisterEvent]
/// for the current boot. Later events attach entity attributes and populate creative tabs.
public final class RegistryEventAdapter {
    private RegistryEventAdapter() {}

    private static volatile StartupRegistryRuntime runtime = new StartupRegistryRuntime(nodeLabel());

    /** The runtime for the current epoch, used when wiring the registration passes. */
    public static StartupRegistryRuntime runtime() {
        return runtime;
    }

    /// Reports undelivered entries from the previous boot before replacing its runtime.
    public static void beginBoot() {
        StartupRegistryRuntime previous = runtime;
        if (previous != null && !previous.isFullyDrained()) {
            previous.reportUndelivered(message -> NekoJS.LOGGER.error(
                    "[NEKO-4079] Discarded undelivered STARTUP staging from a previous boot: {}", message));
        }
        runtime = new StartupRegistryRuntime(nodeLabel());
    }

    public static void onRegister(RegisterEvent event) {
        ResourceKey<? extends Registry<?>> key = event.getRegistryKey();
        StartupRegistryRuntime current = runtime;
        current.collectOnce();
        current.drainFor(key, (registry, id, supplier) -> registerInto(event, registry, id, supplier))
                .errors().forEach(error -> NekoJS.LOGGER.error(
                        "[NEKO-4078] STARTUP registry entry '{}' was rejected by registry '{}' (node {}, source {}): {}",
                                error.definition(), error.registry() == null ? "?" : error.registry().identifier(),
                                error.node(), error.source(), error.message()));
    }

    /** Reports staged entries whose native registration pass never consumed them. */
    public static void onLoadComplete() {
        runtime.reportUndelivered(message -> NekoJS.LOGGER.error("[NEKO-4079] {}", message));
    }

    /// Attaches attributes collected during entity type registration.
    public static void onEntityAttributeCreation(EntityAttributeCreationEvent event) {
        EntityTypeBuilder.drainPendingAttributes().forEach(event::put);
    }

    /// Resolves items assigned to this tab via `groupTab` after item registration.
    public static void onBuildCreativeTabContents(BuildCreativeModeTabContentsEvent event) {
        var tabId = event.getTabKey().identifier();
        ItemBuilder.GROUP_ASSIGNMENTS.entrySet().stream()
                .filter(entry -> entry.getValue().equals(tabId))
                .forEach(entry -> acceptCreativeTabEntry(event, entry.getKey()));
    }

    private static void acceptCreativeTabEntry(BuildCreativeModeTabContentsEvent event, Identifier itemId) {
        // 26.x: Registry.get(Identifier) returns Optional<Reference<Item>>, so take .value()
        //? if >=26 {
        Item item = BuiltInRegistries.ITEM.get(itemId).map(Holder::value).orElse(null);
//?} else {
        /*Item item = BuiltInRegistries.ITEM.get(itemId);
*///?}
        if (item != null && item != Items.AIR) {
            event.accept(new ItemStack(item),
                    CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
        }
    }

    private static String nodeLabel() {
        try {
            return Platform.getLoaderId() + ":" + Platform.getMcVersion();
        } catch (IllegalStateException notBootstrapped) {
            return "neoforge:?";
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void registerInto(
            RegisterEvent event, ResourceKey<? extends Registry<?>> registry, Identifier id, Supplier<?> supplier) {
        event.register((ResourceKey) registry, id, (Supplier) supplier);
    }
}
//?}
