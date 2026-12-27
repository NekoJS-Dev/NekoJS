package com.tkisor.nekojs.wrapper.clientdata;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StableStageGatesEvent;
import com.tkisor.nekojs.api.stage.StageScope;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import com.tkisor.nekojs.core.stage.gate.StageRegistryAccess;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.network.ClientDataSyncPacket;
import com.tkisor.nekojs.network.PlayPacketDispatcher;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.LinkedHashMap;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// `ClientData.sync` sends a key and JSON text through {@link PlayPacketDispatchers}.
/// Reject invalid keys, unsupported values and JSON longer than 32,768 characters before
/// sending. On the client, later writes replace earlier values for the same key.
class ClientDataSyncDomainTest {

    private static final class RecordingDispatcher implements PlayPacketDispatcher {
        final List<ClientDataSyncPacket> broadcast = new ArrayList<>();
        final List<ClientDataSyncPacket> direct = new ArrayList<>();

        @Override
        public void sendToPlayer(ServerPlayer player,
                                 CustomPacketPayload payload) {
            direct.add((ClientDataSyncPacket) payload);
        }

        @Override
        public void sendToAllPlayers(CustomPacketPayload payload) {
            broadcast.add((ClientDataSyncPacket) payload);
        }

        @Override
        public void sendToPlayersTrackingEntityAndSelf(Entity entity,
                                                       CustomPacketPayload payload) {
            throw new UnsupportedOperationException("not used in this fixture");
        }
    }

    private RecordingDispatcher dispatcher;

    @BeforeEach
    void installRecorder() {
        dispatcher = new RecordingDispatcher();
        PlayPacketDispatchers.install(dispatcher);
    }

    @AfterEach
    void restoreNoop() {
        PlayPacketDispatchers.install(PlayPacketDispatchers.NOOP);
        ClientDataStore.SHARED.clear();
    }

    @Test
    void syncPushesKeyValueThroughDispatcherWithLegacyShape() {
        LinkedHashMap<String, Object> value = new LinkedHashMap<>();
        value.put("current", 12);
        value.put("max", 20);
        ClientDataSyncJS.sync("hud:mana", value);

        assertEquals(1, dispatcher.broadcast.size());
        ClientDataSyncPacket packet = dispatcher.broadcast.get(0);
        assertEquals("hud:mana", packet.key());
        assertEquals("{\"current\":12,\"max\":20}", packet.json(),
                "values must serialize to compact JSON text on the wire");
    }

    @Test
    void nonJsonValuesFailExplicitlyWithoutSending() {
        assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.sync("bad", new Object()),
                "host objects are not JSON types and must fail explicitly");
        assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.sync("bad", System.out));
        assertEquals(0, dispatcher.broadcast.size(), "rejected values must not be sent");
    }

    @Test
    void oversizedValuesFailExplicitlyWithoutSending() {
        // Serialized text lands exactly on the limit: a 32766-character string plus two quotes is 32768
        ClientDataSyncJS.sync("big-ok", "x".repeat(32_766));
        assertEquals(1, dispatcher.broadcast.size(), "values at exactly the 32768-char budget must pass");

        assertThrows(IllegalArgumentException.class,
                () -> ClientDataSyncJS.sync("big-bad", "x".repeat(32_767)),
                "values serializing over 32768 chars must fail explicitly (not silently dropped)");
        assertEquals(1, dispatcher.broadcast.size(), "rejected oversized values must not be sent");
    }

    @Test
    void bothSendPathsEnforceTheExactSerializedWireLimit() {
        for (int length : List.of(32_767, 32_768)) {
            String value = "x".repeat(length - 2);
            ClientDataSyncJS.sync("qa", value);
            ClientDataSyncJS.syncTo(null, "qa", value);
            for (var packet : List.of(dispatcher.broadcast.getLast(), dispatcher.direct.getLast())) {
                assertEquals(length, packet.json().length());
                var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
                try {
                    ClientDataSyncPacket.STREAM_CODEC.encode(buf, packet);
                    assertEquals(packet, ClientDataSyncPacket.STREAM_CODEC.decode(buf));
                    assertFalse(buf.isReadable());
                } finally {
                    buf.release();
                }
            }
        }
        String tooLong = "x".repeat(32_767);
        var broadcast = assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.sync("qa", tooLong));
        var direct = assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.syncTo(null, "qa", tooLong));
        assertTrue(broadcast.getMessage().contains("[NEKO-3019]"));
        assertEquals(broadcast.getMessage(), direct.getMessage());
        assertEquals(2, dispatcher.broadcast.size());
        assertEquals(2, dispatcher.direct.size());
    }

    @Test
    void scopedStageSnapshotsHaveASeparateWireBudgetWithoutIncreasingTheScriptLimit() {
        var gates = new StableStageGatesEvent();
        for (int i = 0; i < 500; i++) {
            gates.item(NekoId.of("demo", "rule_" + i), "phase1")
                    .item(NekoId.of("demo", "item_" + i)).scope(StageScope.SERVER).showInViewer();
        }
        var snapshot = CompiledStageGateSnapshot.compile(
                gates.buildDeclarations(), Set.of(), Map.of(), StageRegistryAccess.PERMISSIVE);
        String json = StageWireProtocol.encodeFullSync(Set.of("phase1"), Map.of(), Set.of(), Map.of(), snapshot);
        var packet = new ClientDataSyncPacket(StageWireProtocol.CHANNEL_KEY, json);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        var mirror = new ClientStageMirror();
        try {
            ClientDataSyncPacket.STREAM_CODEC.encode(buf, packet);
            var decoded = ClientDataSyncPacket.STREAM_CODEC.decode(buf);
            assertEquals(packet, decoded);
            StageWireProtocol.applyOnClient(decoded.json(), mirror);
            assertEquals(500, mirror.itemRequiredStages().size());
            assertEquals(List.of("phase1"), mirror.missingStagesForItem(NekoId.of("demo", "item_499")));
        } finally {
            StageWireProtocol.clearCachedSummary(mirror);
            buf.release();
        }
        assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.sync(
                StageWireProtocol.CHANNEL_KEY, "x".repeat(32_767)));
        assertThrows(IllegalArgumentException.class, () -> new ClientDataSyncPacket(
                StageWireProtocol.CHANNEL_KEY, "x".repeat(262_145)));
        assertTrue(dispatcher.broadcast.isEmpty());
    }

    @Test
    void blankAndOverlongKeysAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.sync(" ", 1));
        assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.sync(null, 1));
        assertThrows(IllegalArgumentException.class, () -> ClientDataSyncJS.sync("k".repeat(257), 1));
        assertThrows(IllegalArgumentException.class, () -> new ClientDataSyncPacket("", "{}"),
                "blank keys are rejected at payload construction (decode-side defense)");
        assertEquals(0, dispatcher.broadcast.size());
    }

    @Test
    void sameKeyOverwritesOnTheClientStore() {
        JsonParser parser = new JsonParser();
        ClientDataStore.SHARED.accept("hud:mana", parser.parse("{\"v\":1}"));
        ClientDataStore.SHARED.accept("hud:mana", parser.parse("{\"v\":2}"));
        assertEquals(Map.of("v", 2L), ClientDataStore.SHARED.get("hud:mana"),
                "re-pushed keys must overwrite on the client");
        assertEquals(1, ClientDataStore.SHARED.size());
    }

    @Test
    void storeClearIsComplete() {
        ClientDataStore.SHARED.accept("a", new JsonPrimitive(1));
        ClientDataStore.SHARED.accept("b", new JsonPrimitive(2));
        ClientDataStore.SHARED.clear();
        assertEquals(0, ClientDataStore.SHARED.size());
        assertFalse(ClientDataStore.SHARED.has("a"));
        assertTrue(ClientDataStore.SHARED.keys().isEmpty());
    }
}
