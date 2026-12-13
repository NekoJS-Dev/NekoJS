//? if >=26 {
package com.tkisor.nekojs.api.inject;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests [EntityPDataStore] installation and the [EntityPDataStore.Access] contract
/// with an in-memory store keyed by entity ID. Reads return copies, and writing
/// an empty tag removes the key.
class EntityPDataStoreTest {

    @AfterEach
    void restore() {
        // Install a fresh store so entity data cannot leak between tests.
        EntityPDataStore.install(memoryAccess());
    }

    private static EntityPDataStore.Access memoryAccess() {
        Map<Integer, CompoundTag> containers = new HashMap<>();
        return new EntityPDataStore.Access() {
            private CompoundTag container(int entityId) {
                return containers.computeIfAbsent(entityId, ignored -> new CompoundTag());
            }

            @Override
            public CompoundTag get(int entityId, String key) {
                return container(entityId).getCompound(key).orElseGet(CompoundTag::new).copy();
            }

            @Override
            public void set(int entityId, String key, CompoundTag tag) {
                CompoundTag container = container(entityId);
                if (tag.isEmpty()) {
                    container.remove(key);
                } else {
                    container.put(key, tag.copy());
                }
            }
        };
    }

    @Test
    void installReplacesTheCurrentAccess() {
        EntityPDataStore.Access replacement = memoryAccess();
        EntityPDataStore.install(replacement);
        assertSame(replacement, EntityPDataStore.get());
    }

    @Test
    void getterReturnsDefensiveCopy() {
        EntityPDataStore.Access access = memoryAccess();
        access.set(2, EntityExtension.NEKO_PDATA_KEY, tagOf("hp", 3));

        CompoundTag first = access.get(2, EntityExtension.NEKO_PDATA_KEY);
        CompoundTag second = access.get(2, EntityExtension.NEKO_PDATA_KEY);
        assertNotSame(first, second, "getters must copy");
        assertEquals(3, second.getIntOr("hp", -1));
    }

    @Test
    void emptyWriteRemovesTheKey() {
        EntityPDataStore.Access access = memoryAccess();
        access.set(1, EntityExtension.NEKO_PDATA_KEY, tagOf("mana", 5));
        assertFalse(access.get(1, EntityExtension.NEKO_PDATA_KEY).isEmpty());

        access.set(1, EntityExtension.NEKO_PDATA_KEY, new CompoundTag());
        assertTrue(access.get(1, EntityExtension.NEKO_PDATA_KEY).isEmpty());
    }

    @Test
    void fallbackStoresPerEntityUntilInstalled() {
        EntityPDataStore.install(memoryAccess());
        EntityPDataStore.get().set(10, "k", tagOf("v", 1));
        EntityPDataStore.get().set(11, "k", tagOf("v", 2));

        assertEquals(1, EntityPDataStore.get().get(10, "k").getIntOr("v", -1));
        assertEquals(2, EntityPDataStore.get().get(11, "k").getIntOr("v", -1));
    }

    private static CompoundTag tagOf(String key, int value) {
        CompoundTag tag = new CompoundTag();
        tag.putInt(key, value);
        return tag;
    }

    private static void assertFalse(boolean value) {
        if (value) throw new AssertionError("expected false");
    }
}
//?}
