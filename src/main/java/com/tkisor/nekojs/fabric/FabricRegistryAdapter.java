//? if fabric {
/*package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.wrapper.registry.gen.EntityTypeBuilder;
import com.tkisor.nekojs.wrapper.registry.gen.ItemBuilder;
import com.tkisor.nekojs.wrapper.registry.gen.StartupRegistryRuntime;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
//? if <26.3 {
import net.fabricmc.fabric.api.registry.FuelValueEvents;
//?}
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/// Registers a collected startup epoch through Fabric's vanilla registry sinks.
/// Each pass refreshes the pending registries so co-registered entries are included.
/// ITEM runs after the other registries that can produce block items or spawn eggs;
/// each registry still receives only one pass within the runtime epoch.
///
/// On MC 26.3+, fuel values are attached directly as `DataComponents.COOKING_FUEL` in
/// [ItemBuilder#buildProperties], so a separate fuel event listener is only registered on `<26.3`.
public final class FabricRegistryAdapter {
    private FabricRegistryAdapter() {}

    private static volatile StartupRegistryRuntime runtime = new StartupRegistryRuntime(nodeLabel());

    /// The runtime for the current epoch.
    public static StartupRegistryRuntime runtime() {
        return runtime;
    }

    /// Starts a new game boot: switches to a new epoch and, if the previous boot left staging
    /// undrained, discards it and logs a diagnostic.
    public static void beginBoot() {
        StartupRegistryRuntime previous = runtime;
        if (previous != null && !previous.isFullyDrained()) {
            previous.reportUndelivered(message -> NekoJS.LOGGER.error(
                    "[NEKO-4079] Discarded undelivered STARTUP staging from a previous boot: {}", message));
        }
        runtime = new StartupRegistryRuntime(nodeLabel());
    }

    /// Called by the mod entry after STARTUP scripts have loaded; script-side listeners are already attached.
    public static void onInitialize() {
        StartupRegistryRuntime current = runtime;
        current.collectOnce();
        drainPendingRegistries(current, key -> drainRegistry(current, key));
        // Entity attributes: register the attribute table recorded while EntityTypeBuilder builds.
        // NeoForge consumes the same drainPendingAttributes through EntityAttributeCreationEvent.
        EntityTypeBuilder.drainPendingAttributes()
                .forEach(FabricDefaultAttributeRegistry::register);
        // groupTab assignments: group GROUP_ASSIGNMENTS by tab and register a modifyOutput append
        // (NeoForge consumes them through BuildCreativeModeTabContentsEvent). modifyOutput is a
        // lazy callback and the registries are frozen by now, so resolving items inside it is safe.
        Map<Identifier, List<Identifier>> byTab = new HashMap<>();
        ItemBuilder.GROUP_ASSIGNMENTS.forEach(
                (itemId, tabId) -> byTab.computeIfAbsent(tabId, k -> new ArrayList<>()).add(itemId));
        byTab.forEach((tabId, itemIds) ->
                CreativeModeTabEvents.modifyOutputEvent(
                                ResourceKey.create(Registries.CREATIVE_MODE_TAB, tabId))
                        .register(output -> itemIds.forEach(id ->
                                BuiltInRegistries.ITEM.getOptional(id).ifPresent(item ->
                                        output.accept(new ItemStack(item))))));
        //? if <26.3 {
        // Item fuel (NeoForge uses a getBurnTime override; fabric fills the table through
        // FuelValueEvents.BUILD). This replays on every fuel table build (server start, datapack
        // reload), so it is idempotent.
        if (!ItemBuilder.FUEL_ASSIGNMENTS.isEmpty()) {
            FuelValueEvents.BUILD.register((builder, ctx) ->
                    ItemBuilder.FUEL_ASSIGNMENTS.forEach((id, time) ->
                            BuiltInRegistries.ITEM.getOptional(id).ifPresent(item -> builder.add(item, time))));
        }
        //?}
    }

    static void drainPendingRegistries(StartupRegistryRuntime current,
            Consumer<ResourceKey<? extends Registry<?>>> drain) {
        Set<ResourceKey<? extends Registry<?>>> visited = new HashSet<>();
        Comparator<ResourceKey<? extends Registry<?>>> order = Comparator
                .comparing((ResourceKey<? extends Registry<?>> key) -> key.equals(Registries.ITEM))
                .thenComparing(key -> key.identifier().toString());
        while (true) {
            Set<ResourceKey<? extends Registry<?>>> pending = current.snapshotUndrainedRegistries();
            if (pending.isEmpty() && current.itemRegistrationComplete()) return;
            // Even an empty ITEM pass must finish before stale owned assets can be removed.
            ResourceKey<? extends Registry<?>> next = pending.isEmpty()
                    ? Registries.ITEM : pending.stream().min(order).orElseThrow();
            if (!visited.add(next)) {
                throw new IllegalStateException("[NEKO-4028] Registry pass did not drain its pending content: "
                        + next.identifier());
            }
            drain.accept(next);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void drainRegistry(StartupRegistryRuntime current, ResourceKey<? extends Registry<?>> key) {
        // REGISTRY is the root registry (a registry of registries), so its generic capture does not
        // match any concrete key; narrow it with a raw type.
        Optional<?> resolved = BuiltInRegistries.REGISTRY.get((ResourceKey) key);
        Registry<?> registry = resolved.isPresent() ? (Registry<?>) ((Holder<?>) resolved.get()).value() : null;
        String code = registry == null ? "NEKO-4077" : "NEKO-4078";
        current.drainFor(key, (reg, id, supplier) -> {
            if (registry == null) {
                throw new IllegalStateException("[NEKO-4077] Native registry missing in the Fabric registration window");
            }
            register(registry, id, supplier.get());
        }).errors().forEach(error -> NekoJS.LOGGER.error(
                "[{}] Could not register STARTUP entry '{}' in registry '{}' (node {}, source {}): {}",
                code, error.definition(), error.registry() == null ? key.identifier() : error.registry().identifier(),
                error.node(), error.source(), error.message()));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void register(Registry<?> registry, Identifier id, Object value) {
        Registry.register((Registry) registry, id, value);
    }

    private static String nodeLabel() {
        try {
            return Platform.getLoaderId() + ":" + Platform.getMcVersion();
        } catch (IllegalStateException notBootstrapped) {
            return "fabric:?";
        }
    }
}
*///?}
