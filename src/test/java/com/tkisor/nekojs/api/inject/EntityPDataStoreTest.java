//? if >=26 {
package com.tkisor.nekojs.api.inject;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityPDataStoreTest {

    private static EntityPDataStore.Access fallback() throws ReflectiveOperationException {
        Method factory = EntityPDataStore.class.getDeclaredMethod("fallback");
        factory.setAccessible(true);
        return (EntityPDataStore.Access) factory.invoke(null);
    }

    @Test
    void installReplacesTheCurrentAccess() throws ReflectiveOperationException {
        EntityPDataStore.Access previous = EntityPDataStore.get();
        EntityPDataStore.Access replacement = fallback();
        try {
            EntityPDataStore.install(replacement);
            assertSame(replacement, EntityPDataStore.get());
        } finally {
            EntityPDataStore.install(previous);
        }
    }

    @Test
    void getterReturnsDefensiveCopy() throws ReflectiveOperationException {
        EntityPDataStore.Access access = fallback();
        CompoundTag source = tagOf("hp", 3);
        access.set(2, EntityExtension.NEKO_PDATA_KEY, source);
        source.putInt("hp", 4);

        CompoundTag first = access.get(2, EntityExtension.NEKO_PDATA_KEY);
        assertEquals(3, first.getIntOr("hp", -1));
        first.putInt("hp", 5);
        CompoundTag second = access.get(2, EntityExtension.NEKO_PDATA_KEY);
        assertNotSame(first, second, "getters must copy");
        assertEquals(3, second.getIntOr("hp", -1));
    }

    @Test
    void emptyWriteRemovesTheKey() throws ReflectiveOperationException {
        EntityPDataStore.Access access = fallback();
        access.set(1, EntityExtension.NEKO_PDATA_KEY, tagOf("mana", 5));
        assertFalse(access.get(1, EntityExtension.NEKO_PDATA_KEY).isEmpty());

        access.set(1, EntityExtension.NEKO_PDATA_KEY, new CompoundTag());
        assertTrue(access.get(1, EntityExtension.NEKO_PDATA_KEY).isEmpty());
    }

    @Test
    void fallbackIsolatesEntityIds() throws ReflectiveOperationException {
        EntityPDataStore.Access access = fallback();
        access.set(10, "k", tagOf("v", 1));
        access.set(11, "k", tagOf("v", 2));

        assertEquals(1, access.get(10, "k").getIntOr("v", -1));
        assertEquals(2, access.get(11, "k").getIntOr("v", -1));
    }

    private static CompoundTag tagOf(String key, int value) {
        CompoundTag tag = new CompoundTag();
        tag.putInt(key, value);
        return tag;
    }
}
//?}
