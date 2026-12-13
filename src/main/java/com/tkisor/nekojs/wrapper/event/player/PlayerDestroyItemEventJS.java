package com.tkisor.nekojs.wrapper.event.player;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/// `PlayerEvents.destroyed` dispatches by item ID. For durability breaks, Fabric reports
/// the pre-damage `itemStack` once per break, even when the stack held multiple items.
/// Non-player holders do not produce this event.
@Doc("Fired when a player's item breaks from durability damage (PlayerEvents.destroyed, dispatched by item id).")
@Doc("event.itemStack is the broken stack at the break point (damage capped, count still before the -1 of the broken item).")
@Getter
public class PlayerDestroyItemEventJS {

    @Doc("The player whose item broke.")
    private final ServerPlayer player;

    @Doc("The item stack that broke just before the broken item is removed from it.")
    private final ItemStack itemStack;

    public PlayerDestroyItemEventJS(ServerPlayer player, ItemStack itemStack) {
        this.player = player;
        this.itemStack = itemStack;
    }
}
