//? if neoforge {
package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.event.EventBusForgeBridge;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.StablePlayerAdvancementEvent;
import com.tkisor.nekojs.api.event.StablePlayerChatEvent;
import com.tkisor.nekojs.api.event.StablePlayerDimensionChangeEvent;
import com.tkisor.nekojs.api.event.StablePlayerEvent;
import com.tkisor.nekojs.wrapper.event.player.InventoryChangedEventJS;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.player.*;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Player event group for server scripts: login and logout, chat, tick, respawn, crafting and
 * smelting, and inventory changes (crafting, smelting, destruction, and inventory events dispatch by item).
 */
@Doc("Player event group for server scripts: login/logout, chat, tick, respawn, crafting/smelting, and inventory changes.")
public interface PlayerEvents {
    EventGroup GROUP = EventGroup.of("PlayerEvents");

    /** Fired when a player logs in to the server. */
    @Doc("Fired when a player logs in to the server.")
    EventBusJS<PlayerEvent.PlayerLoggedInEvent, Void> LOGGED_IN =
            transition("loggedIn", PlayerEvent.PlayerLoggedInEvent.class);

    /** Fired when a player logs out from the server. */
    @Doc("Fired when a player logs out from the server.")
    EventBusJS<PlayerEvent.PlayerLoggedOutEvent, Void> LOGGED_OUT =
            transition("loggedOut", PlayerEvent.PlayerLoggedOutEvent.class);

    /** Fired when a player sends a chat message on the server. */
    @Doc("Fired when a player sends a chat message on the server.")
    EventBusJS<ServerChatEvent, Void> CHAT =
            GROUP.server("chat", ServerChatEvent.class, api -> {
                api.versioned();
                api.stable()
                        .when(NeoForgePlayerChatScope::isPacketChat)
                        .view(StablePlayerChatEvent.class, NeoForgeStableEventProjections::playerChat)
                        .cancellable()
                        .scriptTypes(ScriptType.SERVER);
            });

    /** Fired at the end of each server-side player tick. */
    @Doc("Fired at the end of each server-side player tick.")
    EventBusJS<PlayerTickEvent.Post, Void> TICK_POST =
            transition("tickPost", PlayerTickEvent.Post.class);

    /** Fired at the start of each server-side player tick. */
    @Doc("Fired at the start of each server-side player tick.")
    EventBusJS<PlayerTickEvent.Pre, Void> TICK_PRE =
            transition("tickPre", PlayerTickEvent.Pre.class);

    /** Fired when a player entity is cloned (for example on respawn or dimension change). */
    @Doc("Fired when a player entity is cloned (e.g., on respawn or returning from The End).")
    EventBusJS<PlayerEvent.Clone, Void> CLONED =
            transition("cloned", PlayerEvent.Clone.class);

    /** Fired after a player respawns. */
    @Doc("Fired after a player respawns.")
    EventBusJS<PlayerEvent.PlayerRespawnEvent, Void> RESPAWNED =
            transition("respawned", PlayerEvent.PlayerRespawnEvent.class);

    /** Fired when a player changes dimensions. */
    @Doc("Fired when a player changes dimensions.")
    EventBusJS<PlayerEvent.PlayerChangedDimensionEvent, Void> CHANGED_DIMENSION =
            GROUP.server("changedDimension", PlayerEvent.PlayerChangedDimensionEvent.class, api -> {
                api.versioned();
                api.stable()
                        .when(event -> event.getEntity() instanceof ServerPlayer player
                                && ServerLevelEventThread.isCurrent(player.level())
                                && event.getFrom() != null && event.getTo() != null
                                && !event.getFrom().equals(event.getTo()))
                        .view(StablePlayerDimensionChangeEvent.class, NeoForgeStableEventProjections::playerChangedDimension)
                        .scriptTypes(ScriptType.SERVER);
            });

    /// Reports completion of an advancement with display information, even when chat announcements are disabled.
    @Doc("Fired when a player completes an advancement with display information, regardless of chat announcements.")
    EventBusJS<AdvancementEvent.AdvancementEarnEvent, Void> ADVANCEMENT =
            GROUP.server("advancement", AdvancementEvent.AdvancementEarnEvent.class, api -> {
                api.versioned();
                api.stable()
                        .when(event -> event.getEntity() instanceof ServerPlayer player
                                && ServerLevelEventThread.isCurrent(player.level()))
                        .view(StablePlayerAdvancementEvent.class, NeoForgeStableEventProjections::playerAdvancement)
                        .scriptTypes(ScriptType.SERVER);
            });

    /** Fired when a player opens a container menu. */
    @Doc("Fired when a player opens a container menu.")
    EventBusJS<PlayerContainerEvent.Open, Void> CONTAINER_OPENED =
            GROUP.server("containerOpened", PlayerContainerEvent.Open.class, api -> {
                api.versioned().when(event -> !(event instanceof NeoForgeContainerEvents.NautilusOpen));
                api.stable()
                        .when(event -> event.getEntity() instanceof ServerPlayer player
                                && ServerLevelEventThread.isCurrent(player.level())
                                && player.containerMenu == event.getContainer())
                        .view(StablePlayerEvent.class, NeoForgeStableEventProjections::player)
                        .scriptTypes(ScriptType.SERVER);
            });

    /**
     * Cross-version compatibility alias for {@link #CONTAINER_OPENED}. Scripts should migrate to
     * {@code containerOpened}.
     */
    @Doc("Deprecated alias for containerOpened.")
    @Deprecated
    EventBusJS<PlayerContainerEvent.Open, Void> INVENTORY_OPENED =
            GROUP.server("inventoryOpened", PlayerContainerEvent.Open.class, api -> api.versioned());

    /** Fired when a player closes a container menu. */
    @Doc("Fired when a player closes a container menu.")
    EventBusJS<PlayerContainerEvent.Close, Void> CONTAINER_CLOSED =
            GROUP.server("containerClosed", PlayerContainerEvent.Close.class, api -> {
                api.versioned();
                api.stable()
                        .when(event -> NeoForgeContainerEvents.isStableClose(event)
                                && ServerLevelEventThread.isCurrent(event.getEntity().level()))
                        .view(StablePlayerEvent.class, NeoForgeStableEventProjections::player)
                        .scriptTypes(ScriptType.SERVER);
            });

    /**
     * Cross-version compatibility alias for {@link #CONTAINER_CLOSED}. Scripts should migrate to
     * {@code containerClosed}.
     */
    @Doc("Deprecated alias for containerClosed.")
    @Deprecated
    EventBusJS<PlayerContainerEvent.Close, Void> INVENTORY_CLOSED =
            GROUP.server("inventoryClosed", PlayerContainerEvent.Close.class, api -> api.versioned());

    /** Fired when a player interacts with an entity on the server. */
    @Doc("Fired when a player interacts with an entity on the server.")
    EventBusJS<PlayerInteractEvent.EntityInteract, Void> ENTITY_INTERACT =
            GROUP.server("entityInteract", PlayerInteractEvent.EntityInteract.class, api -> {
                api.versioned();
                api.stable()
                        .when(event -> event.getEntity() instanceof ServerPlayer
                                && ServerLevelEventThread.isCurrent(event.getLevel()))
                        .view(StablePlayerEvent.class, NeoForgeStableEventProjections::player)
                        .cancellable()
                        .scriptTypes(ScriptType.SERVER);
            });

    /** Fired when a player crafts an item; optionally dispatches by the crafted item id. */
    @Doc("Fired when a player crafts an item; optionally dispatches by the crafted item id.")
    EventBusJS<PlayerEvent.ItemCraftedEvent, Item> CRAFTED =
            GROUP.server("crafted", PlayerEvent.ItemCraftedEvent.class,
                    PlayerItemEvents.byItem(PlayerEvent.ItemCraftedEvent::getCrafting), api -> {
                        api.versioned();
                        PlayerItemEvents.stable(api, PlayerEvents::isCurrentPlayerTransition,
                                e -> NeoForgeStableEventProjections.playerItem(e.getEntity(), e.getCrafting()));
                    });

    /** Fired when a player takes a smelted item from a furnace; optionally dispatches by item id. */
    @Doc("Fired when a player takes a smelted item from a furnace; optionally dispatches by item id.")
    EventBusJS<PlayerEvent.ItemSmeltedEvent, Item> SMELTED =
            GROUP.server("smelted", PlayerEvent.ItemSmeltedEvent.class,
                    PlayerItemEvents.byItem(PlayerEvent.ItemSmeltedEvent::getSmelting), api -> {
                        api.versioned();
                        PlayerItemEvents.stable(api,
                                e -> isCurrentPlayerTransition(e) && NeoForgeSmeltingRouting.isStable(e),
                                e -> NeoForgeStableEventProjections.playerItem(e.getEntity(), e.getSmelting()));
                    });

    /** Fired when a player's item breaks or is destroyed; optionally dispatches by item id. */
    @Doc("Fired when a player's item breaks or is destroyed; optionally dispatches by item id.")
    EventBusJS<PlayerDestroyItemEvent, Item> DESTROYED =
            GROUP.server("destroyed", PlayerDestroyItemEvent.class,
                    PlayerItemEvents.byItem(PlayerDestroyItemEvent::getOriginal), api -> {
                        api.versioned().when(NeoForgeShieldDestruction::isNative);
                        PlayerItemEvents.stable(api,
                                e -> isCurrentPlayerTransition(e) && NeoForgeShieldDestruction.isStable(e),
                                e -> NeoForgeStableEventProjections.playerItem(e.getEntity(), e.getOriginal()));
                    });

    /** Player inventory change: dispatched by item id ({@code PlayerEvents.inventoryChanged('minecraft:stone', ...)}). */
    @Doc("Fired when a player's inventory changes; optionally dispatches by item id.")
    EventBusJS<InventoryChangedEventJS, Item> INVENTORY_CHANGED =
            PlayerItemEvents.inventoryChanged(GROUP);

    private static <E extends PlayerEvent> EventBusJS<E, Void> transition(String name, Class<E> type) {
        return GROUP.server(name, type, api -> {
            api.versioned();
            api.stable().when(PlayerEvents::isCurrentPlayerTransition)
                    .view(StablePlayerEvent.class, NeoForgeStableEventProjections::player)
                    .scriptTypes(ScriptType.SERVER);
        });
    }

    private static boolean isCurrentPlayerTransition(PlayerEvent event) {
        return event.getEntity() instanceof ServerPlayer player && ServerLevelEventThread.isCurrent(player.level());
    }

    EventBusForgeBridge FORGE_BRIDGE = EventBusForgeBridge.create(NeoForge.EVENT_BUS)
            .bind(LOGGED_IN)
            .bind(LOGGED_OUT)
            .bind(CHAT)
            // Tick and interaction callbacks run on both sides. Only server instances may enter SERVER scripts.
            .bind(TICK_POST, e -> !e.getEntity().level().isClientSide())
            .bind(TICK_PRE, e -> !e.getEntity().level().isClientSide())
            .bind(CLONED)
            .bind(RESPAWNED)
            .bind(CHANGED_DIMENSION)
            .bind(ADVANCEMENT)
            .bind(CONTAINER_OPENED)
            .bind(INVENTORY_OPENED)
            .bind(CONTAINER_CLOSED)
            .bind(INVENTORY_CLOSED)
            .bind(ENTITY_INTERACT, e -> !e.getLevel().isClientSide())
            .bind(CRAFTED)
            .bind(SMELTED)
            .bind(DESTROYED, NeoForgeShieldDestruction::forwardNative);
}
//?}
