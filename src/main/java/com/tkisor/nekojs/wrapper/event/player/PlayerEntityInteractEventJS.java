package com.tkisor.nekojs.wrapper.event.player;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;

/// `PlayerEvents.entityInteract` fires on the server when a player right-clicks
/// an entity, not when attacking it. Return `true` to cancel the interaction.
@Doc("Fired when a player interacts (right-clicks) an entity (PlayerEvents.entityInteract).")
@Doc("Return true to cancel the interaction.")
@Getter
public class PlayerEntityInteractEventJS {

    @Doc("The interacting player.")
    private final ServerPlayer player;

    @Doc("The entity being interacted with.")
    private final Entity target;

    @Doc("The hand used (main hand or off hand).")
    private final InteractionHand hand;

    public PlayerEntityInteractEventJS(ServerPlayer player, Entity target, InteractionHand hand) {
        this.player = player;
        this.target = target;
        this.hand = hand;
    }
}
