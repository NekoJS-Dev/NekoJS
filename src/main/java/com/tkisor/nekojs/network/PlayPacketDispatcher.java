package com.tkisor.nekojs.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/// Sends play-phase payloads from the server to clients. Drop sends with no reachable
/// target without interrupting scripts. Before installation, [PlayPacketDispatchers]
/// drops sends and warns once.
public interface PlayPacketDispatcher {

    /** Sends to a single player. */
    void sendToPlayer(ServerPlayer player, CustomPacketPayload payload);

    /// Send the tracking audience its own projection. A player receives a separate owner packet.
    default void sendPData(Entity entity, boolean self, CustomPacketPayload payload, PDataSyncPacket fallback) {
        if (self) sendToPlayer((ServerPlayer) entity, payload);
        else sendToPlayersTrackingEntityAndSelf(entity, payload);
    }

    /** Sends to every online player. */
    void sendToAllPlayers(CustomPacketPayload payload);

    /** Sends to the players tracking the entity; when the entity is a player, it is included too. */
    void sendToPlayersTrackingEntityAndSelf(Entity entity, CustomPacketPayload payload);
}
