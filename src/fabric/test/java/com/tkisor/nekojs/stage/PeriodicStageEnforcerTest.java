package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class PeriodicStageEnforcerTest {
    @BeforeAll
    static void bootstrap() {
        assertTrue(VanillaRegistryProbe.registryMetadataAvailable(), "Equipment transfer requires vanilla items.");
    }

    @Test
    void emptyEquipmentDoesNotTouchAnyDestination() {
        assertFalse(PeriodicStageEnforcer.relocateEquipment(ItemStack.EMPTY, true, true,
                ignored -> fail("An empty slot should not be changed."),
                ignored -> fail("There is nothing to store."), ignored -> fail("There is nothing to drop.")));
    }

    @Test
    void deniedStorageWithAllowedDropDetachesTheStackExactlyOnce() {
        var initial = new ItemStack(Holder.direct(Items.IRON_HELMET, DataComponentMap.EMPTY), 1);
        var slot = new AtomicReference<>(initial);
        var dropped = new AtomicInteger();
        assertTrue(PeriodicStageEnforcer.relocateEquipment(initial, false, true, slot::set,
                ignored -> fail("Storage is blocked."), stack -> {
                    assertTrue(slot.get().isEmpty());
                    assertSame(initial, stack);
                    dropped.addAndGet(stack.getCount());
                }));
        assertEquals(1, dropped.get());
        assertTrue(slot.get().isEmpty());
    }

    @Test
    void twoLockedPiecesStayInTheirOwnSlotsWhenNeitherStorageNorDropIsAllowed() {
        for (var item : List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE)) {
            var equipped = new ItemStack(Holder.direct(item, DataComponentMap.EMPTY), 1);
            assertFalse(PeriodicStageEnforcer.relocateEquipment(equipped, false, false,
                    ignored -> fail("Keep the original slot."), ignored -> fail("Storage is blocked."),
                    ignored -> fail("Dropping is blocked.")));
            assertSame(item, equipped.getItem());
            assertEquals(1, equipped.getCount());
        }
    }

    @Test
    void anOffhandStackIsConservedAcrossEveryInventoryCapacityAndDropPolicy() {
        for (boolean canDrop : List.of(false, true)) {
            for (int space = 0; space <= 16; space++) {
                var slot = new AtomicReference<>(new ItemStack(Holder.direct(Items.STONE, DataComponentMap.EMPTY), 16));
                var stored = new AtomicInteger();
                var dropped = new AtomicInteger();
                int capacity = space;
                boolean changed = PeriodicStageEnforcer.relocateEquipment(slot.get(), true, canDrop,
                        slot::set, stack -> {
                            assertTrue(slot.get().isEmpty(), "The stack cannot merge into itself.");
                            stored.set(stack.split(capacity).getCount());
                        }, stack -> {
                            assertTrue(canDrop, "A denied drop must not invoke the toss path.");
                            dropped.addAndGet(stack.getCount());
                        });
                assertEquals(space, stored.get());
                assertEquals(canDrop ? 16 - space : 0, dropped.get());
                assertEquals(16, slot.get().getCount() + stored.get() + dropped.get());
                assertEquals(canDrop || space > 0, changed);
            }
        }
    }
}
