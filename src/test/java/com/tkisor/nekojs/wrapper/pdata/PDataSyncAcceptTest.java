package com.tkisor.nekojs.wrapper.pdata;

import com.tkisor.nekojs.network.PDataSyncPacket;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks client mirrors by entity ID. Older revisions are ignored; the same revision
/// may replace or clear data. Disconnecting clears all mirrors and revisions.
class PDataSyncAcceptTest {

    @AfterEach
    void reset() {
        PDataSyncService.clearClientMirrors();
    }

    private static CompoundTag tagOf(String key, int value) {
        CompoundTag tag = new CompoundTag();
        tag.putInt(key, value);
        return tag;
    }

    @Test
    void acceptStoresAndMirrorsReadBackByEntityId() {
        PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 1, tagOf("mana", 5)));
        assertTrue(PDataSyncService.hasPendingClientData(7), "revision-1 data must be stored");
    }

    @Test
    void equalRevisionOverwritesAndReceivedTagsAreIsolated() {
        CompoundTag first = tagOf("mana", 5);
        PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 3, first));
        first.putInt("mana", 99);
        assertEquals(5, new PersistentDataJS(() -> PDataSyncService.clientMirrorById(7), tag -> {}).getInt("mana"));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 3, tagOf("mana", 12)));
        CompoundTag read = PDataSyncService.clientMirrorById(7);
        read.putInt("mana", 99);
        assertEquals(12, new PersistentDataJS(() -> PDataSyncService.clientMirrorById(7), tag -> {}).getInt("mana"));
    }

    @Test
    void staleRevisionIsIgnored() {
        PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 3, tagOf("mana", 30)));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 1, tagOf("mana", 10)));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 2, new CompoundTag()));

        assertTrue(PDataSyncService.hasPendingClientData(7), "stale empty packet must not clear the current mirror");
        PDataSyncService.acceptClientSync(new PDataSyncPacket(7, 4, new CompoundTag()));
        assertFalse(PDataSyncService.hasPendingClientData(7), "empty-data packet clears the mirror");
    }

    @Test
    void emptyDataClearsAndEqualRevisionOverwrites() {
        PDataSyncService.acceptClientSync(new PDataSyncPacket(1, 1, tagOf("a", 1)));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(2, 1, tagOf("b", 2)));

        PDataSyncService.acceptClientSync(new PDataSyncPacket(1, 1, new CompoundTag()));
        assertFalse(PDataSyncService.hasPendingClientData(1), "entity 1 cleared");
        assertTrue(PDataSyncService.hasPendingClientData(2), "entity 2 untouched");

        PDataSyncService.clientMirrorById(1).putInt("local", 10);
        assertTrue(PDataSyncService.clientMirrorById(1).isEmpty(), "missing mirrors are independent");
        PDataSyncService.acceptClientSync(new PDataSyncPacket(1, 1, tagOf("a", 3)));
        assertEquals(tagOf("a", 3), PDataSyncService.clientMirrorById(1));

        // Resending the same data at the same revision leaves the mirror unchanged.
        PDataSyncService.acceptClientSync(new PDataSyncPacket(2, 1, tagOf("b", 2)));
        assertTrue(PDataSyncService.hasPendingClientData(2));
    }

    @Test
    void reusedEntityIdContinuesRevisionAndRejectsDelayedOldPacket() {
        PDataSyncService.acceptClientSync(new PDataSyncPacket(9, 7, tagOf("old", 1)));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(9, 8, new CompoundTag()));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(9, 6, tagOf("delayed", 99)));
        assertFalse(PDataSyncService.hasPendingClientData(9), "delayed old data must not resurrect after removal");

        PDataSyncService.acceptClientSync(new PDataSyncPacket(9, 9, tagOf("new", 2)));

        assertTrue(PDataSyncService.hasPendingClientData(9), "replacement entity must publish a fresh mirror");
        assertEquals(2, new PersistentDataJS(() -> PDataSyncService.clientMirrorById(9), tag -> {}).getInt("new"));
    }

    @Test
    void clearClientMirrorsWipesEverything() {
        PDataSyncService.acceptClientSync(new PDataSyncPacket(1, 1, tagOf("a", 1)));
        PDataSyncService.acceptClientSync(new PDataSyncPacket(2, 1, tagOf("b", 2)));

        PDataSyncService.clearClientMirrors();
        assertFalse(PDataSyncService.hasPendingClientData(1));
        assertFalse(PDataSyncService.hasPendingClientData(2));
        assertEquals(0, mirrorOfCleared(1).size(), "cleared entity must mirror to empty");
    }

    private static CompoundTag mirrorOfCleared(int entityId) {
        return PDataSyncService.clientMirrorById(entityId);
    }
}
