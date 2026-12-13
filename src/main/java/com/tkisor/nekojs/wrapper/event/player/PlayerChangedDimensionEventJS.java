package com.tkisor.nekojs.wrapper.event.player;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/// `PlayerEvents.changedDimension` exposes the player and two `ResourceKey<Level>`
/// values: `from` identifies the dimension left and `to` the dimension entered.
@Doc("Fired when a player changes dimension (PlayerEvents.changedDimension).")
@Doc("event.from / event.to are ResourceKey<Level> of the old and new dimensions.")
@Getter
public class PlayerChangedDimensionEventJS {

    @Doc("The player who changed dimension.")
    private final ServerPlayer player;

    @Doc("The dimension the player left (ResourceKey<Level>).")
    private final ResourceKey<Level> from;

    @Doc("The dimension the player entered (ResourceKey<Level>).")
    private final ResourceKey<Level> to;

    public PlayerChangedDimensionEventJS(ServerPlayer player, ResourceKey<Level> from, ResourceKey<Level> to) {
        this.player = player;
        this.from = from;
        this.to = to;
    }
}
