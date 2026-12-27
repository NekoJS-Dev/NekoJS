package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.StablePlayerAdvancementEvent;
import com.tkisor.nekojs.api.event.StablePlayerDimensionChangeEvent;
import com.tkisor.nekojs.api.event.StablePlayerEvent;
import com.tkisor.nekojs.fabric.event.FabricStableEventProjections;
import com.tkisor.nekojs.wrapper.event.player.InventoryChangedEventJS;
import com.tkisor.nekojs.wrapper.event.player.PlayerAdvancementEventJS;
import com.tkisor.nekojs.wrapper.event.player.PlayerChangedDimensionEventJS;
import com.tkisor.nekojs.wrapper.event.player.PlayerContainerEventJS;
import com.tkisor.nekojs.wrapper.event.player.PlayerCraftedEventJS;
import com.tkisor.nekojs.wrapper.event.player.PlayerDestroyItemEventJS;
import com.tkisor.nekojs.fabric.event.FabricPlayerEventBindings;
import com.tkisor.nekojs.wrapper.event.player.PlayerEntityInteractEventJS;
import net.minecraft.world.item.Item;

/// Mixin-backed events join the other Fabric server bindings under the `PlayerEvents` group name.
@Doc("Player event group for server scripts: containers, crafting, smelting, item break, advancements, entity interaction, dimension changes, and inventory updates.")
public interface PlayerEvents {
    /** Event group published as {@code PlayerEvents}. */
    EventGroup GROUP = EventGroup.of("PlayerEvents");

    /** Fired when a player opens a container menu. */
    @Doc("Fired on the server when a player opens a container menu. Only visible in server_scripts.")
    EventBusJS<PlayerContainerEventJS, Void> CONTAINER_OPENED =
            GROUP.server("containerOpened", PlayerContainerEventJS.class, api -> {
                api.versioned();
                api.stable()
                        .when(event -> ServerLevelEventThread.isCurrent(event.getPlayer().level()))
                        .view(StablePlayerEvent.class, FabricStableEventProjections::playerContainer)
                        .scriptTypes(ScriptType.SERVER);
            });

    /** Deprecated alias for {@link #CONTAINER_OPENED}; prefer {@code containerOpened}. */
    @Deprecated
    @Doc("Deprecated alias for containerOpened; prefer PlayerEvents.containerOpened.")
    EventBusJS<PlayerContainerEventJS, Void> INVENTORY_OPENED =
            GROUP.server("inventoryOpened", PlayerContainerEventJS.class, api -> api.versioned());

    /** Fired when a player closes a container menu. */
    @Doc("Fired on the server when a player closes a container menu. Only visible in server_scripts.")
    EventBusJS<PlayerContainerEventJS, Void> CONTAINER_CLOSED =
            GROUP.server("containerClosed", PlayerContainerEventJS.class, api -> {
                api.versioned().when(event -> !FabricPlayerEventBindings.isStableContainerClose(event));
                api.stable()
                        .when(event -> FabricPlayerEventBindings.isStableContainerClose(event)
                                && ServerLevelEventThread.isCurrent(event.getPlayer().level()))
                        .view(StablePlayerEvent.class, FabricStableEventProjections::playerContainer)
                        .scriptTypes(ScriptType.SERVER);
            });

    /** Deprecated alias for {@link #CONTAINER_CLOSED}; prefer {@code containerClosed}. */
    @Deprecated
    @Doc("Deprecated alias for containerClosed; prefer PlayerEvents.containerClosed.")
    EventBusJS<PlayerContainerEventJS, Void> INVENTORY_CLOSED =
            GROUP.server("inventoryClosed", PlayerContainerEventJS.class, api -> api.versioned());

    /** Fired when a player crafts an item; dispatched by the resulting item. */
    @Doc("Fired on the server when a player crafts an item; dispatched by the resulting item. Only visible in server_scripts.")
    EventBusJS<PlayerCraftedEventJS, Item> CRAFTED =
            resultTake("crafted");

    /** Fired when a player takes a smelted item from a furnace; dispatched by the resulting item. */
    @Doc("Fired on the server when a player takes a smelted result; dispatched by the resulting item. Only visible in server_scripts.")
    EventBusJS<PlayerCraftedEventJS, Item> SMELTED =
            resultTake("smelted");

    /** Fired when a player's item breaks from durability loss; dispatched by item. */
    @Doc("Fired on the server when a player's item breaks; dispatched by item. Only visible in server_scripts.")
    EventBusJS<PlayerDestroyItemEventJS, Item> DESTROYED =
            GROUP.server("destroyed", PlayerDestroyItemEventJS.class,
                    PlayerItemEvents.byItem(PlayerDestroyItemEventJS::getItemStack), api -> {
                        api.versioned().when(event -> FabricPlayerEventBindings.isDestructionPublished(event, false));
                        PlayerItemEvents.stable(api,
                                event -> FabricPlayerEventBindings.isDestructionPublished(event, true)
                                        && ServerLevelEventThread.isCurrent(event.getPlayer().level()),
                                FabricStableEventProjections::playerDestroyed);
                    });

    /// Reports completion of an advancement with display information, even when chat announcements are disabled.
    @Doc("Fired when a player completes an advancement with display information, regardless of chat announcements.")
    EventBusJS<PlayerAdvancementEventJS, Void> ADVANCEMENT =
            GROUP.server("advancement", PlayerAdvancementEventJS.class, api -> {
                api.versioned().when(event -> !FabricPlayerEventBindings.isStableAdvancement(event));
                api.stable()
                        .when(FabricPlayerEventBindings::isStableAdvancement)
                        .view(StablePlayerAdvancementEvent.class, FabricStableEventProjections::playerAdvancement)
                        .scriptTypes(ScriptType.SERVER);
            });

    /** Fired when a player interacts with an entity; returning true cancels the interaction. */
    @Doc("Fired on the server when a player interacts with an entity.")
    @Doc("Cancellable: return true to cancel interaction packet handling. Only visible in server_scripts.")
    EventBusJS<PlayerEntityInteractEventJS, Void> ENTITY_INTERACT =
            GROUP.add("entityInteract", ScriptType.SERVER,
                    EventBusJS.of(PlayerEntityInteractEventJS.class, true), api -> {
                        api.versioned().when(event -> !FabricPlayerEventBindings.isStableInteraction(event));
                        api.stable()
                                .when(FabricPlayerEventBindings::isStableInteraction)
                                .view(StablePlayerEvent.class, FabricStableEventProjections::playerEntityInteract)
                                .cancellable()
                                .scriptTypes(ScriptType.SERVER);
                    });

    /** Fired when a player changes dimensions. */
    @Doc("Fired on the server when a player changes dimensions. Only visible in server_scripts.")
    EventBusJS<PlayerChangedDimensionEventJS, Void> CHANGED_DIMENSION =
            GROUP.server("changedDimension", PlayerChangedDimensionEventJS.class, api -> {
                api.versioned();
                api.stable()
                        .when(event -> event.getPlayer() != null && ServerLevelEventThread.isCurrent(event.getPlayer().level())
                                && event.getFrom() != null && event.getTo() != null
                                && !event.getFrom().equals(event.getTo()))
                        .view(StablePlayerDimensionChangeEvent.class, FabricStableEventProjections::playerChangedDimension)
                        .scriptTypes(ScriptType.SERVER);
            });

    /** Fired when a player's inventory slot changes; dispatched by item. */
    @Doc("Fired on the server when an item in a player's inventory changes; dispatched by item. Only visible in server_scripts.")
    EventBusJS<InventoryChangedEventJS, Item> INVENTORY_CHANGED =
            PlayerItemEvents.inventoryChanged(GROUP);

    private static EventBusJS<PlayerCraftedEventJS, Item> resultTake(String name) {
        return GROUP.server(name, PlayerCraftedEventJS.class,
                PlayerItemEvents.byItem(PlayerCraftedEventJS::getResult), api -> {
                    api.versioned().when(event -> !FabricPlayerEventBindings.isStableResultTake(event));
                    PlayerItemEvents.stable(api, PlayerEvents::isCurrentStableResultTake,
                            FabricStableEventProjections::playerCrafted);
                });
    }

    private static boolean isCurrentStableResultTake(PlayerCraftedEventJS event) {
        return FabricPlayerEventBindings.isStableResultTake(event)
                && ServerLevelEventThread.isCurrent(event.getPlayer().level());
    }
}
