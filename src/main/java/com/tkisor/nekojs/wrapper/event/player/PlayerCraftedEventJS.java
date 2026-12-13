package com.tkisor.nekojs.wrapper.event.player;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/// Fabric payload for `PlayerEvents.crafted` and `PlayerEvents.smelted`, dispatched by
/// item ID when a player takes the result from a crafting grid or furnace output slot.
/// `result` is the produced stack. `container` holds crafting inputs and is `null` for smelting.
@Doc("Fired when a player takes a crafted or smelted item (PlayerEvents.crafted / smelted, dispatched by item id).")
@Doc("event.result is the produced stack; event.container (crafted only) is the crafting input container, null for smelted.")
@Getter
public class PlayerCraftedEventJS {

    @Doc("The player who crafted or smelted the item.")
    private final ServerPlayer player;

    @Doc("The produced item stack (crafting output / furnace output).")
    private final ItemStack result;

    @Doc("The crafting input container (crafted only); null for smelted (furnace has no equivalent member).")
    private final Container container;

    public PlayerCraftedEventJS(ServerPlayer player, ItemStack result, Container container) {
        this.player = player;
        this.result = result;
        this.container = container;
    }
}
