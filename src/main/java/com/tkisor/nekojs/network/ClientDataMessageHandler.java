//? if neoforge {
package com.tkisor.nekojs.network;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataStore;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import com.tkisor.nekojs.NekoJS;

/// Routes stage synchronization to the stage mirror and other JSON values to `clientData`
/// on the client main thread. Malformed updates are logged and discarded.
public final class ClientDataMessageHandler {

    private ClientDataMessageHandler() {}

    /** Server to client: intercepts reserved stage sync payloads or updates the client data key-value store. */
    public static void handleOnClient(ClientDataSyncPacket payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            try {
                if (StageWireProtocol.CHANNEL_KEY.equals(payload.key())) {
                    StageWireProtocol.applyOnClient(payload.json(), ClientStageMirror.SHARED);
                    return;
                }
                JsonElement json = JsonParser.parseString(payload.json());
                ClientDataStore.SHARED.accept(payload.key(), json);
            } catch (Exception e) {
                NekoJS.LOGGER.warn(
                        "Discarding malformed client data sync for key '{}': {}", payload.key(), e.getMessage());
            }
        });
    }
}
//?}
