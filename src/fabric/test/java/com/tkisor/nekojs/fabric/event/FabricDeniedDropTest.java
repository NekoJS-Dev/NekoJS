package com.tkisor.nekojs.fabric.event;

import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ShulkerBoxSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class FabricDeniedDropTest {
    @BeforeAll
    static void bootstrap() {
        assertTrue(VanillaRegistryProbe.registryMetadataAvailable(), "Drop recovery requires vanilla items.");
    }

    @Test
    void preflightFindsTheOriginalCursorOrSlotAndNeverTreatsSlotSwapsAsTosses() {
        var item = Holder.direct(Items.STONE, DataComponentMap.builder().set(DataComponents.MAX_STACK_SIZE, 64).build());
        var cursor = new ItemStack(item, 10);
        var slotStack = new ItemStack(item, 20);
        var container = new SimpleContainer(1);
        container.setItem(0, slotStack);
        // ShulkerBoxSlot keeps the same constructor across 26.1–26.4 and inherits Slot.getItem().
        List<Slot> slots = List.of(new ShulkerBoxSlot(container, 0, 0, 0));
        int outside = AbstractContainerMenu.SLOT_CLICKED_OUTSIDE;
        for (int button : List.of(0, 1)) {
            for (var action : List.of(ContainerInput.PICKUP, ContainerInput.QUICK_MOVE)) {
                assertSame(cursor, FabricItemEventBindingsV2.menuDropSource(outside, button, action, cursor, slots));
                assertTrue(FabricItemEventBindingsV2.menuDropSource(0, button, action, cursor, slots).isEmpty());
            }
            assertSame(slotStack, FabricItemEventBindingsV2.menuDropSource(
                    0, button, ContainerInput.THROW, ItemStack.EMPTY, slots));
            assertTrue(FabricItemEventBindingsV2.menuDropSource(0, button, ContainerInput.THROW, cursor, slots).isEmpty());
        }
        assertTrue(FabricItemEventBindingsV2.menuDropSource(0, 40, ContainerInput.SWAP, ItemStack.EMPTY, slots).isEmpty());
        assertTrue(FabricItemEventBindingsV2.menuDropSource(1, 0, ContainerInput.THROW, ItemStack.EMPTY, slots).isEmpty());
        assertTrue(FabricItemEventBindingsV2.menuDropSource(outside, 2, ContainerInput.PICKUP, cursor, slots).isEmpty());
        assertEquals(10, cursor.getCount());
        assertEquals(20, container.getItem(0).getCount());
    }

    @Test
    void emptyTossCannotModifyInventoryOrCursor() {
        assertTrue(FabricItemEventBindingsV2.restoreDeniedDrop(ItemStack.EMPTY,
                ignored -> fail("There is nothing to insert."), ItemStack.EMPTY,
                ignored -> fail("There is nothing to restore.")).isEmpty());
    }

    @Test
    void partialInventoryAndCursorMergesReturnOnlyTheUnplacedRemainder() {
        var stone = Holder.direct(Items.STONE, DataComponentMap.builder().set(DataComponents.MAX_STACK_SIZE, 64).build());
        var source = new ItemStack(stone, 10);
        var cursor = new AtomicReference<>(new ItemStack(stone, 60));
        var overflow = FabricItemEventBindingsV2.restoreDeniedDrop(source,
                stack -> stack.shrink(3), cursor.get(), cursor::set);
        assertEquals(64, cursor.get().getCount());
        assertEquals(3, overflow.getCount());
        assertEquals(10, source.getCount(), "The intercepted stack must remain unchanged.");
    }

    @Test
    void anOccupiedCursorKeepsTheFirstPieceAndLeavesTheSecondForVanillaRecovery() {
        var cursor = new AtomicReference<>(ItemStack.EMPTY);
        var helmet = new ItemStack(Holder.direct(Items.IRON_HELMET, DataComponentMap.EMPTY), 1);
        var chest = new ItemStack(Holder.direct(Items.IRON_CHESTPLATE, DataComponentMap.EMPTY), 1);
        var first = FabricItemEventBindingsV2.restoreDeniedDrop(helmet,
                ignored -> {}, cursor.get(), cursor::set);
        var second = FabricItemEventBindingsV2.restoreDeniedDrop(chest,
                ignored -> {}, cursor.get(), cursor::set);
        assertTrue(first.isEmpty());
        assertSame(Items.IRON_HELMET, cursor.get().getItem());
        assertSame(Items.IRON_CHESTPLATE, second.getItem());
        assertEquals(2, cursor.get().getCount() + second.getCount());
    }
}
