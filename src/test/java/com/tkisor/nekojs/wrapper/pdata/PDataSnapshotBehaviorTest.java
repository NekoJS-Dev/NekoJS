package com.tkisor.nekojs.wrapper.pdata;

import com.tkisor.nekojs.network.PDataDeltaPacket;
import com.tkisor.nekojs.network.PDataSyncPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PDataSnapshotBehaviorTest {
    @AfterEach
    void reset() {
        PDataSyncService.resetServerState();
        PDataSyncService.clearClientMirrors();
    }

    @Test
    void exactBinaryLimitPassesAndOverflowClearsUntilRecovery() {
        CompoundTag tag = new CompoundTag();
        tag.putByteArray("bytes", new byte[0]);
        int overhead = PDataUpdate.encodedSize(new PDataSyncPacket(8, 1, tag));
        tag.putByteArray("bytes", new byte[32768 - overhead]);
        var initial = PDataUpdate.prepare(8, 1, null, tag);
        assertEquals(32768, PDataUpdate.encodedSize(initial.payload()));
        PDataSyncService.acceptClientSync(initial.full());
        CompoundTag oversized = new CompoundTag();
        oversized.putByteArray("bytes", new byte[32769 - overhead]);
        var clear = PDataUpdate.prepare(8, 2, tag, oversized);
        assertTrue(clear.full().data().isEmpty());
        assertFalse(oversized.isEmpty());
        PDataSyncService.acceptClientSync(clear.full());
        assertFalse(PDataSyncService.hasPendingClientData(8));
        var recovery = PDataUpdate.prepare(8, 3, clear.full().data(), tag);
        assertSame(recovery.full(), recovery.payload());
        PDataSyncService.acceptClientSync(recovery.full());
        assertEquals(tag, PDataSyncService.clientMirrorById(8));
        CompoundTag unicode = new CompoundTag();
        unicode.putString("x", "猫".repeat(12000));
        assertTrue(PDataUpdate.prepare(8, 4, null, unicode).full().data().isEmpty());
    }

    @Test
    void deltaReplacesNestedValuesAndRemovesKeysAcrossTheWire() {
        CompoundTag previous = new CompoundTag();
        previous.putString("unchanged", "a".repeat(8192));
        previous.putString("removed", "gone");
        var before = new PersistentDataJS(() -> previous, ignored -> {});
        before.putList("items", List.of(Map.of("id", "a", "count", 2), Map.of("id", "b")));
        before.put("nested", Map.of("old", 1));
        CompoundTag next = previous.copy();
        new PersistentDataJS(() -> next, ignored -> {}).remove("removed")
                .put("nested", Map.of("new", 2)).putList("items", List.of(Map.of("id", "c")));
        var update = PDataUpdate.prepare(3, 2, previous, next);
        var delta = assertInstanceOf(PDataDeltaPacket.class, update.payload());
        assertFalse(delta.changed().contains("unchanged"));
        assertTrue(delta.removed().contains("removed"));
        assertTrue(PDataUpdate.encodedSize(delta) < 128);
        PDataSyncService.acceptClientSync(new PDataSyncPacket(3, 1, previous));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            PDataDeltaPacket.STREAM_CODEC.encode(buf, delta);
            PDataSyncService.acceptClientDelta(PDataDeltaPacket.STREAM_CODEC.decode(buf));
        } finally {
            buf.release();
        }
        assertEquals(next, PDataSyncService.clientMirrorById(3));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(3, 3, new CompoundTag()));
        PDataSyncService.acceptClientDelta(delta);
        assertFalse(PDataSyncService.hasPendingClientData(3));
    }

    @Test
    void hiddenFieldsAreFilteredBeforeSizingAndDiffing() {
        var policy = new PDataSyncPolicy(new CompoundTag());
        policy.visibility("secret", "server");
        policy.visibility("quest", "owner");
        CompoundTag raw = new CompoundTag();
        raw.putByteArray("secret", new byte[60000]);
        raw.putInt("quest", 1);
        raw.putInt("level", 5);
        var watchers = policy.visible(raw, false);
        var self = policy.visible(raw, true);
        assertEquals(1, watchers.size());
        assertTrue(watchers.contains("level"));
        assertEquals(2, self.size());
        assertTrue(self.contains("quest"));
        assertFalse(self.contains("secret"));
        assertFalse(PDataUpdate.prepare(8, 1, null, self).full().data().isEmpty());
        raw.putInt("quest", 2);
        assertNull(PDataUpdate.prepare(8, 2, watchers, policy.visible(raw, false)));
        policy.visibility("quest", "public");
        assertTrue(policy.visible(raw, false).contains("quest"));
        assertThrows(IllegalArgumentException.class, () -> policy.visibility("secret", "typo"));
        assertEquals(1, policy.interval());
        assertThrows(IllegalArgumentException.class, () -> policy.interval(0));
        policy.interval(10);
        assertEquals(10, policy.interval());
        assertThrows(UnsupportedOperationException.class, () -> PersistentDataJS.readOnly(CompoundTag::new).setSyncInterval(2));
        assertThrows(UnsupportedOperationException.class, () -> PersistentDataJS.readOnly(CompoundTag::new).setVisibility("x", "server"));
    }

    @Test
    void trackingAndClearingUnpublishedIdsNeverAllocateRevisions() {
        for (int id = 1; id <= 512; id++) {
            assertNull(PDataSyncService.trackingSnapshot(id, new CompoundTag()));
            assertNull(PDataSyncService.clearSnapshot(id));
        }
        CompoundTag first = new CompoundTag();
        first.putInt("mana", 5);
        for (int id = 1; id <= 512; id++) {
            assertEquals(1, PDataSyncService.trackingSnapshot(id, first).revision());
        }
    }

    @Test
    void clearMaintainsMonotonicSequenceUntilServerStop() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("mana", 5);
        var first = PDataSyncService.trackingSnapshot(9, tag);
        assertEquals(1, first.revision());
        var clear = PDataSyncService.clearSnapshot(9);
        assertEquals(2, clear.revision());
        PDataSyncService.acceptClientSync(clear);
        PDataSyncService.acceptClientSync(first);
        assertFalse(PDataSyncService.hasPendingClientData(9));
        assertEquals(3, PDataSyncService.trackingSnapshot(9, new CompoundTag()).revision());
        assertEquals(4, PDataSyncService.trackingSnapshot(9, tag).revision());
        PDataSyncService.resetServerState();
        assertNull(PDataSyncService.clearSnapshot(9));
        assertEquals(1, PDataSyncService.trackingSnapshot(9, tag).revision());
    }
}
