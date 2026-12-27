package com.tkisor.nekojs.wrapper.clientdata;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.network.ClientDataSyncPacket;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import net.minecraft.server.level.ServerPlayer;

/// Server scripts use `ClientData` to send JSON values that clients read with `clientData.get(key)`.
/// Updates replace the previous value for a key. Disconnects and world changes clear client data.
/// Unsupported or oversized values raise [IllegalArgumentException] in the sending script.
@Doc("Server-side API to push key-value data to clients; client scripts read it via clientData.get(key).")
@Doc("Values must be JSON types (string/number/bool/object/array/null); re-pushed keys overwrite on the client.")
public final class ClientDataSyncJS {

    private ClientDataSyncJS() {}

    /** Pushes the value to every online player. */
    @Doc("Pushes the value under the key to every connected player.")
    @Param(name = "key", value = "data key the client reads with clientData.get(key)")
    @Param(name = "value", value = "JSON-compatible value (string/number/bool/object/array/null)")
    public static void sync(String key, Object value) {
        var packet = createPacket(key, value);
        PlayPacketDispatchers.get().sendToAllPlayers(packet);
    }

    /** Pushes the value to one player. */
    @Doc("Pushes the value under the key to one specific player.")
    @Param(name = "player", value = "the receiving server-side player")
    @Param(name = "key", value = "data key the client reads with clientData.get(key)")
    @Param(name = "value", value = "JSON-compatible value (string/number/bool/object/array/null)")
    public static void syncTo(ServerPlayer player, String key, Object value) {
        var packet = createPacket(key, value);
        PlayPacketDispatchers.get().sendToPlayer(player, packet);
    }

    private static ClientDataSyncPacket createPacket(String key, Object value) {
        return ClientDataSyncPacket.fromScript(key, ClientDataStore.toJsonElement(value).toString());
    }
}
