package com.tkisor.nekojs.wrapper.network;

import com.tkisor.nekojs.network.NekoScriptPayload;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
//? if neoforge {
//? if >=26 {
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
//?} else {
/*import net.neoforged.neoforge.network.PacketDistributor;
*///?}
//?} else {
/*import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
*///?}

public class NetworkJS {

    private static NekoScriptPayload scriptPayload(String channel, CompoundTag data) {
        return new NekoScriptPayload(channel, data != null ? data : new CompoundTag());
    }

    /**
     * Client scripts only: sends to the server.
     */
    public static void sendToServer(String channel, CompoundTag data) {
        NekoScriptPayload payload = scriptPayload(channel, data);
//? if neoforge {
//? if >=26 {
        ClientPacketDistributor.sendToServer(payload);
//?} else {
        /*PacketDistributor.sendToServer(payload);
*///?}
//?} else {
/*        ClientPlayNetworking.send(payload);
*///?}
    }

    /**
     * Server scripts only: sends to the given player.
     */
    public static void sendToPlayer(ServerPlayer player, String channel, CompoundTag data) {
        PlayPacketDispatchers.get().sendToPlayer(player, scriptPayload(channel, data));
    }

    /**
     * Server scripts only: sends to everyone.
     */
    public static void sendToAll(String channel, CompoundTag data) {
        PlayPacketDispatchers.get().sendToAllPlayers(scriptPayload(channel, data));
    }
}
