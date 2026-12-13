package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;

/// Fabric notification for `ServerEvents.datapackSync`. A null `player` denotes a sync
/// to all players after reload. The event cannot be cancelled.
@Doc("Fired when datapack-synced content should be (re)sent to players.")
@Doc("player is null when syncing to all players after a reload.")
@Getter
public class DatapackSyncEventJS {

    @Doc("The player being synced to, or null when syncing all players (reload).")
    private final ServerPlayer player;

    @Doc("The server's player list.")
    private final PlayerList playerList;

    public DatapackSyncEventJS(ServerPlayer player, PlayerList playerList) {
        this.player = player;
        this.playerList = playerList;
    }
}
