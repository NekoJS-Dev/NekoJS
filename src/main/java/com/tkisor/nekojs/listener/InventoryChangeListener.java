package com.tkisor.nekojs.listener;

import com.google.common.collect.MapMaker;
import com.tkisor.nekojs.bindings.event.PlayerEvents;
import com.tkisor.nekojs.wrapper.event.player.InventoryChangedEventJS;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.item.ItemStack;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;

/// Attaches one listener per player and dispatches nonempty stack changes
/// from the player's own inventory, keyed by item.
public final class InventoryChangeListener implements ContainerListener {

    // Weak identity keys distinguish cloned players. Serialize attachment, not just map insertion.
    private static final Map<Player, InventoryChangeListener> CACHE =
            Collections.synchronizedMap(new MapMaker().weakKeys().makeMap());

    // A cached listener must not keep its own weak key alive.
    private final WeakReference<Player> playerRef;

    private InventoryChangeListener(Player player) {
        this.playerRef = new WeakReference<>(player);
    }

    /// Attaches one listener to this player's inventory menu on first use.
    public static InventoryChangeListener getOrCreate(Player player) {
        return CACHE.computeIfAbsent(player, p -> {
            InventoryChangeListener listener = new InventoryChangeListener(p);
            p.inventoryMenu.addSlotListener(listener);
            return listener;
        });
    }

    @Override
    public void slotChanged(AbstractContainerMenu container, int index, ItemStack stack) {
        if (stack.isEmpty() || !PlayerEvents.INVENTORY_CHANGED.hasListeners()) {
            return;
        }
        Player player = playerRef.get();
        if (player == null) {
            return;
        }
        var slot = container.getSlot(index);
        if (slot.container != player.getInventory()) {
            return;
        }
        var key = stack.getItem();
        PlayerEvents.INVENTORY_CHANGED.post(
                new InventoryChangedEventJS(player, stack, slot.getContainerSlot()), key);
    }

    @Override
    public void dataChanged(AbstractContainerMenu container, int id, int value) {
    }
}
