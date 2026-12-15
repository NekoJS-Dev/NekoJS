package com.tkisor.nekojs.network;

import com.tkisor.nekojs.wrapper.network.NetworkJS;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that decoding rejects malformed or oversized payloads and that [NetworkJS]
/// routes outgoing data through the play dispatcher. Loader disconnects and network
/// thread behavior are outside this JVM test.
class NetworkPayloadDefenseLineTest {

    @AfterEach
    void restoreNoopDispatcher() {
        PlayPacketDispatchers.install(PlayPacketDispatchers.NOOP);
    }

    private static FriendlyByteBuf vanillaBuf() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    @Test
    void illegalChannelOnWireIsRejectedAtDecode() {
        StringBuilder channel = new StringBuilder();
        for (int i = 0; i < 65; i++) channel.append('a');
        FriendlyByteBuf buf = vanillaBuf();
        try {
            buf.writeUtf(channel.toString());
            buf.writeByte(0x0a);
            buf.writeByte(0x00);
            assertThrows(IllegalArgumentException.class,
                    () -> NekoScriptPayload.CODEC.decode(
                            new RegistryFriendlyByteBuf(buf, RegistryAccess.EMPTY)),
                    "over-long channel from the wire must be rejected at decode, not silently accepted");
        } finally {
            buf.release();
        }
    }

    @Test
    void blankChannelOnWireIsRejectedAtDecode() {
        FriendlyByteBuf buf = vanillaBuf();
        try {
            buf.writeUtf("");
            buf.writeByte(0x0a);
            buf.writeByte(0x00);
            assertThrows(IllegalArgumentException.class,
                    () -> NekoScriptPayload.CODEC.decode(
                            new RegistryFriendlyByteBuf(buf, RegistryAccess.EMPTY)),
                    "blank channel from the wire must be rejected at decode");
        } finally {
            buf.release();
        }
    }

    @Test
    void malformedNbtOnWireIsRejectedAtDecode() {
        // A truncated NBT payload can fail with a decoder exception or, outside the game,
        // an error while initializing crash reporting. Neither may produce a payload.
        FriendlyByteBuf buf = vanillaBuf();
        try {
            buf.writeUtf("ch");
            buf.writeByte(0x0a);
            buf.writeByte(0x03);
            buf.writeShort(4);
            buf.writeBytes(new byte[] {'m', 'a'});
            Throwable thrown = assertThrows(Throwable.class,
                    () -> NekoScriptPayload.CODEC.decode(
                            new RegistryFriendlyByteBuf(buf, RegistryAccess.EMPTY)),
                    "malformed NBT must fail decode loudly (platform disconnects), never decode into a payload");
            // Do not count a failed test assertion as a decoder failure.
            assertFalse(thrown instanceof AssertionError,
                    "decode failure must originate from the NBT path, not from a test assertion");
        } finally {
            buf.release();
        }
    }

    @Test
    void oversizedPackHashListIsRejectedAtDecode() {
        FriendlyByteBuf buf = vanillaBuf();
        try {
            buf.writeVarInt(257);
            assertThrows(IllegalArgumentException.class,
                    () -> PackHashListPayload.STREAM_CODEC.decode(buf),
                    "hash entry count above the wire ceiling must be rejected");
        } finally {
            buf.release();
        }
    }

    @Test
    void oversizedPackBundleIsRejectedAtDecode() {
        FriendlyByteBuf buf = vanillaBuf();
        try {
            buf.writeVarInt(257);
            assertThrows(IllegalArgumentException.class,
                    () -> PackBundlePayload.STREAM_CODEC.decode(buf),
                    "pack count above the wire ceiling must be rejected");
        } finally {
            buf.release();
        }
    }

    @Test
    void overlongShowErrorListStringIsRejectedAtDecode() {
        FriendlyByteBuf buf = vanillaBuf();
        try {
            buf.writeVarInt(1);
            buf.writeVarInt(300_000);
            assertThrows(Exception.class,
                    () -> ShowErrorListPacket.STREAM_CODEC.decode(buf),
                    "string longer than the packet ceiling must fail decode");
        } finally {
            buf.release();
        }
    }

    @Test
    void blankClientDataKeyOnWireIsRejectedAtDecode() {
        FriendlyByteBuf buf = vanillaBuf();
        try {
            buf.writeUtf("");
            buf.writeUtf("{}");
            assertThrows(IllegalArgumentException.class,
                    () -> ClientDataSyncPacket.STREAM_CODEC.decode(
                            new RegistryFriendlyByteBuf(buf, RegistryAccess.EMPTY)),
                    "blank client-data key from the wire must be rejected at decode");
        } finally {
            buf.release();
        }
    }

    /** Recording dispatcher: pins the send route and the payload shape of NetworkJS. */
    private static final class RecordingDispatcher implements PlayPacketDispatcher {
        final List<Sent> sent = new ArrayList<>();

        record Sent(String method, CustomPacketPayload payload) {}

        @Override
        public void sendToPlayer(ServerPlayer player,
                                 CustomPacketPayload payload) {
            sent.add(new Sent("player", payload));
        }

        @Override
        public void sendToAllPlayers(CustomPacketPayload payload) {
            sent.add(new Sent("all", payload));
        }

        @Override
        public void sendToPlayersTrackingEntityAndSelf(Entity entity,
                                                       CustomPacketPayload payload) {
            sent.add(new Sent("tracking", payload));
        }
    }

    @Test
    void networkSendRoutesThroughInstalledDispatcherWithLegacyPayloadShape() {
        RecordingDispatcher dispatcher = new RecordingDispatcher();
        PlayPacketDispatchers.install(dispatcher);
        assertSame(dispatcher, PlayPacketDispatchers.get(), "installed dispatcher must be the one in use");

        CompoundTag tag = new CompoundTag();
        tag.putInt("v", 1);
        NetworkJS.sendToPlayer(null, "ch", tag);
        NetworkJS.sendToAll("ch", null);

        assertEquals(2, dispatcher.sent.size());
        NekoScriptPayload toPlayer = (NekoScriptPayload) dispatcher.sent.get(0).payload();
        assertEquals("ch", toPlayer.channel());
        assertEquals(tag, toPlayer.data());
        NekoScriptPayload toAll = (NekoScriptPayload) dispatcher.sent.get(1).payload();
        assertEquals("ch", toAll.channel());
        assertEquals(new CompoundTag(), toAll.data(), "null data must be normalized to an empty tag");
        assertEquals("player", dispatcher.sent.get(0).method());
        assertEquals("all", dispatcher.sent.get(1).method());

        toAll.data().putInt("local", 2);
        NetworkJS.sendToPlayer(null, "ch", null);
        NekoScriptPayload next = (NekoScriptPayload) dispatcher.sent.get(2).payload();
        assertTrue(next.data().isEmpty(), "each null send must receive its own empty tag");
    }

    /// The fallback dispatcher must drop sends without throwing.
    @Test
    void noopDispatcherDropsSendsWithoutThrowing() {
        PlayPacketDispatchers.install(PlayPacketDispatchers.NOOP);
        assertDoesNotThrow(() -> NetworkJS.sendToPlayer(null, "ch", new CompoundTag()));
        assertDoesNotThrow(() -> NetworkJS.sendToAll("ch", new CompoundTag()));
    }
}
