package com.tkisor.nekojs.wrapper.event.item;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/// `ItemEvents.entityInteracted` reports a right-click on an entity, not an attack.
/// Fabric dispatches by the item in the interacting hand. Returning `true` cancels
/// the interaction.
@Doc("Fired when a player interacts (right-click) with an entity (ItemEvents.entityInteracted). Dispatched by the item in the main hand.")
@Doc("Cancellable: return true to cancel the interaction.")
@Getter
public class PlayerEntityInteractEventJS {

    @Doc("The player interacting.")
    private final Player player;

    @Doc("The entity being interacted with.")
    private final Entity target;

    @Doc("The item stack held in the interacting hand.")
    private final ItemStack item;

    @Doc("The interacting hand.")
    private final InteractionHand hand;

    public PlayerEntityInteractEventJS(Player player, Entity target, ItemStack item, InteractionHand hand) {
        this.player = player;
        this.target = target;
        this.item = item;
        this.hand = hand;
    }
}
