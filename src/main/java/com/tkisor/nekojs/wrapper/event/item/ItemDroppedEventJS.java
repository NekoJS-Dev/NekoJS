package com.tkisor.nekojs.wrapper.event.item;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/// Fabric payload for `ItemEvents.dropped` on a player toss, excluding death drops.
/// Scripts can cancel the spawn by returning `true`. This payload exposes the player and
/// stack, not the item entity supplied by NeoForge's cancellable `ItemTossEvent`.
/// Cancelling the spawn does not itself restore the stack to the inventory.
@Doc("Fired when a player tosses an item from their inventory. Return true to cancel the spawn. Cancellation does not return the stack.")
@Doc("Members: player / item (ItemStack).")
@Getter
public class ItemDroppedEventJS {

    @Doc("The player dropping the item.")
    private final Player player;

    @Doc("The item stack being dropped.")
    private final ItemStack item;

    public ItemDroppedEventJS(Player player, ItemStack item) {
        this.player = player;
        this.item = item;
    }
}
