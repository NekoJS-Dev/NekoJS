package com.tkisor.nekojs.listener;

import com.tkisor.nekojs.bindings.event.PlayerEvents;
import com.tkisor.nekojs.wrapper.event.player.InventoryChangedEventJS;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.item.ItemStack;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/// Attaches one listener per player and dispatches nonempty stack changes
/// from the player's own inventory, keyed by item.
public final class InventoryChangeListener implements ContainerListener {

    /// Each listener holds its player strongly, so weak keys alone do not release these entries.
    private static final Map<Player, InventoryChangeListener> CACHE = Collections.synchronizedMap(new WeakHashMap<>());

    private final Player player;

    private InventoryChangeListener(Player player) {
        this.player = player;
    }

    /** Returns the listener for a player, creating it and attaching it to inventoryMenu when it is missing. */
    public static InventoryChangeListener getOrCreate(Player player) {
        return CACHE.computeIfAbsent(player, p -> {
            InventoryChangeListener listener = new InventoryChangeListener(p);
            p.inventoryMenu.addSlotListener(listener);
            return listener;
        });
    }

    @Override
    public void slotChanged(AbstractContainerMenu container, int index, ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        if (!PlayerEvents.INVENTORY_CHANGED.hasListeners()) {
            return;
        }
        if (container.getSlot(index).container != player.getInventory()) {
            return;
        }
        var key = stack.getItem();
        PlayerEvents.INVENTORY_CHANGED.post(
                new InventoryChangedEventJS(player, stack, container.getSlot(index).getContainerSlot()),
                key);
    }

    @Override
    public void dataChanged(AbstractContainerMenu container, int id, int value) {
    }
}
