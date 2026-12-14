package com.tkisor.nekojs.network;

import com.tkisor.nekojs.bindings.event.NetworkEvents;
import com.tkisor.nekojs.wrapper.event.server.ModificationSyncWire;
import com.tkisor.nekojs.wrapper.network.NetworkDataEventJS;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
//? if neoforge {
import net.neoforged.neoforge.network.handling.IPayloadContext;
//?}

/// Routes {@link NekoScriptPayload} by channel to {@link NetworkEvents#SERVER} or
/// {@link NetworkEvents#CLIENT}. Loader receivers must switch to the receiving side's
/// main thread before posting because listeners may access game state.
public final class NetworkMessageHandler {

    private NetworkMessageHandler() {}

    /// Posts a client packet with its sender on the server main thread.
    public static void postServerEvent(NekoScriptPayload payload, ServerPlayer sender) {
        NetworkDataEventJS event = new NetworkDataEventJS(payload.channel(), payload.data(), sender);
        NetworkEvents.SERVER.post(event, payload.channel());
    }

    /// Handles modification sync internally and posts other packets on the client main thread.
    public static void postClientEvent(NekoScriptPayload payload) {
        postClientEvent(payload, null);
    }

    public static void postClientEvent(NekoScriptPayload payload, Connection connection) {
        if (ModificationSyncWire.CHANNEL.equals(payload.channel())) {
            if (connection == null) ModificationSyncWire.handleClient(payload.data());
            else ModificationSyncWire.handleClient(payload.data(), connection);
            return;
        }
        NetworkDataEventJS event = new NetworkDataEventJS(payload.channel(), payload.data(), null);
        NetworkEvents.CLIENT.post(event, payload.channel());
    }

//? if neoforge {
    public static void handleScriptPayloadOnServer(NekoScriptPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer sender = context.player() instanceof ServerPlayer sp ? sp : null;
            postServerEvent(payload, sender);
        });
    }

    public static void handleScriptPayloadOnClient(NekoScriptPayload payload, IPayloadContext context) {
        Connection connection = context.connection();
        context.enqueueWork(() -> postClientEvent(payload, connection));
    }
//?}
}
