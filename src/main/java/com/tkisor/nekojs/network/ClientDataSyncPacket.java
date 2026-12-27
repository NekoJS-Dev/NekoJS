package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataStore;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/// Sends a key followed by JSON text from server to client, both as UTF-8 strings.
public record ClientDataSyncPacket(String key, String json) implements CustomPacketPayload {

    private static final int MAX_JSON_CHARS = 32_768;
    // A stage snapshot can contain scoped rules for hundreds of items. Even three-byte
    // UTF-8 characters stay within the clientbound payload budget at this ceiling.
    private static final int MAX_STAGE_CHARS = 262_144;

    public ClientDataSyncPacket {
        if (key == null || key.isBlank() || key.length() > ClientDataStore.MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Client data key must be non-blank and at most "
                    + ClientDataStore.MAX_KEY_LENGTH + " characters");
        }
        checkLength(key, json, limitFor(key));
    }

    public static ClientDataSyncPacket fromScript(String key, String json) {
        checkLength(key, json, MAX_JSON_CHARS);
        return new ClientDataSyncPacket(key, json);
    }

    private static int limitFor(String key) {
        return StageWireProtocol.CHANNEL_KEY.equals(key) ? MAX_STAGE_CHARS : MAX_JSON_CHARS;
    }

    private static void checkLength(String key, String json, int limit) {
        if (json.length() > limit) {
            throw new IllegalArgumentException(
                    "[NEKO-3019] Client data value for key '" + key + "' serializes to " + json.length()
                            + " chars, over the " + limit + " limit");
        }
    }

    public static final Type<ClientDataSyncPacket> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(NekoJS.MODID, "client_data_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ClientDataSyncPacket> STREAM_CODEC =
            StreamCodec.ofMember(ClientDataSyncPacket::write, ClientDataSyncPacket::read);

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(key, ClientDataStore.MAX_KEY_LENGTH);
        buf.writeUtf(json, limitFor(key));
    }

    private static ClientDataSyncPacket read(RegistryFriendlyByteBuf buf) {
        String key = buf.readUtf(ClientDataStore.MAX_KEY_LENGTH);
        return new ClientDataSyncPacket(key, buf.readUtf(limitFor(key)));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
