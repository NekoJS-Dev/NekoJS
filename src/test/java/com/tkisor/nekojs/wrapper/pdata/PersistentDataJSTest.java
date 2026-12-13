package com.tkisor.nekojs.wrapper.pdata;

import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.LongArrayTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Array reads and writes use defensive copies. Mutating a returned array must neither change
/// the underlying NBT nor mark the data dirty.
class PersistentDataJSTest {

    private static List<UnaryOperator<PersistentDataJS>> mutations() {
        CompoundTag child = new CompoundTag();
        child.putInt("value", 1);
        return List.of(
                p -> p.remove("key"),
                p -> p.putByte("key", (byte) 1),
                p -> p.putShort("key", (short) 1),
                p -> p.putInt("key", 1),
                p -> p.putLong("key", 1L),
                p -> p.putFloat("key", 1f),
                p -> p.putDouble("key", 1d),
                p -> p.putString("key", "text"),
                p -> p.putBoolean("key", true),
                p -> p.putByteArray("key", new byte[] {1}),
                p -> p.putIntArray("key", new int[] {1}),
                p -> p.putLongArray("key", new long[] {1}),
                p -> p.putCompound("key", child),
                p -> p.merge(child));
    }

    @ParameterizedTest
    @MethodSource("mutations")
    void singleWritesOnlyMarkDirtyAfterSaving(UnaryOperator<PersistentDataJS> write) {
        CompoundTag source = new CompoundTag();
        source.putInt("key", 42);
        CompoundTag original = source.copy();
        var calls = new ArrayList<String>();
        PersistentDataJS data = new PersistentDataJS(() -> {
            calls.add("read");
            return source.copy();
        }, tag -> {
            assertNotEquals(source, tag);
            calls.add("save");
        }, () -> calls.add("dirty"), () -> calls.add("sync"));
        assertSame(data, write.apply(data));
        assertEquals(List.of("read", "save", "dirty"), calls);

        calls.clear();
        PersistentDataJS failing = new PersistentDataJS(source::copy, tag -> {
            throw new IllegalStateException("fixture rejection");
        }, () -> calls.add("dirty"), () -> calls.add("sync"));
        assertThrows(IllegalStateException.class, () -> write.apply(failing));
        assertEquals(List.of(), calls);

        PersistentDataJS mirror = PersistentDataJS.readOnly(() -> source);
        assertThrows(UnsupportedOperationException.class, () -> write.apply(mirror));
        assertEquals(original, source);
    }

    @Test
    void arrayGettersReturnDefensiveCopiesAndDoNotMarkDirty() {
        CompoundTag tag = new CompoundTag();
        tag.put("bytes", new ByteArrayTag(new byte[] {1, 2, 3}));
        tag.put("ints", new IntArrayTag(new int[] {4, 5, 6}));
        tag.put("longs", new LongArrayTag(new long[] {7L, 8L, 9L}));

        AtomicInteger dirty = new AtomicInteger();
        PersistentDataJS pdata = new PersistentDataJS(() -> tag, t -> {}, dirty::incrementAndGet, () -> {});

        byte[] bytes = pdata.getByteArray("bytes");
        bytes[0] = 99;
        assertArrayEquals(new byte[] {1, 2, 3}, ((ByteArrayTag) tag.get("bytes")).getAsByteArray());

        int[] ints = pdata.getIntArray("ints");
        ints[0] = 99;
        assertArrayEquals(new int[] {4, 5, 6}, ((IntArrayTag) tag.get("ints")).getAsIntArray());

        long[] longs = pdata.getLongArray("longs");
        longs[0] = 99L;
        assertArrayEquals(new long[] {7L, 8L, 9L}, ((LongArrayTag) tag.get("longs")).getAsLongArray());

        byte[] bytesViaGet = (byte[]) pdata.get("bytes");
        bytesViaGet[1] = 88;
        int[] intsViaGet = (int[]) pdata.get("ints");
        intsViaGet[1] = 88;
        long[] longsViaGet = (long[]) pdata.get("longs");
        longsViaGet[1] = 88L;

        assertArrayEquals(new byte[] {1, 2, 3}, ((ByteArrayTag) tag.get("bytes")).getAsByteArray());
        assertArrayEquals(new int[] {4, 5, 6}, ((IntArrayTag) tag.get("ints")).getAsIntArray());
        assertArrayEquals(new long[] {7L, 8L, 9L}, ((LongArrayTag) tag.get("longs")).getAsLongArray());

        assertEquals(0, dirty.get(), "array reads must not fire the dirty marker");
    }

    @Test
    void arrayPutsCopySourceArrays() {
        CompoundTag tag = new CompoundTag();
        AtomicInteger dirty = new AtomicInteger();
        PersistentDataJS pdata = new PersistentDataJS(() -> tag, t -> {}, dirty::incrementAndGet, () -> {});

        byte[] bytes = {1, 2, 3};
        int[] ints = {4, 5, 6};
        long[] longs = {7L, 8L, 9L};
        pdata.putByteArray("bytes", bytes);
        pdata.putIntArray("ints", ints);
        pdata.putLongArray("longs", longs);

        bytes[0] = 99;
        ints[0] = 99;
        longs[0] = 99L;

        assertArrayEquals(new byte[] {1, 2, 3}, ((ByteArrayTag) tag.get("bytes")).getAsByteArray());
        assertArrayEquals(new int[] {4, 5, 6}, ((IntArrayTag) tag.get("ints")).getAsIntArray());
        assertArrayEquals(new long[] {7L, 8L, 9L}, ((LongArrayTag) tag.get("longs")).getAsLongArray());
    }

    @Test
    void failedEditNeverChangesTheSourceOrMarksItDirty() {
        CompoundTag source = new CompoundTag();
        source.putInt("mana", 5);
        AtomicInteger saves = new AtomicInteger();
        AtomicInteger dirty = new AtomicInteger();
        PersistentDataJS pdata = new PersistentDataJS(() -> source,
                tag -> saves.incrementAndGet(), dirty::incrementAndGet, () -> {});

        assertThrows(IllegalStateException.class, () -> pdata.edit(tag -> {
            tag.putInt("mana", 99);
            throw new IllegalStateException("fixture rejection");
        }));
        assertEquals(5, pdata.getInt("mana"));
        assertEquals(0, saves.get());
        assertEquals(0, dirty.get());
    }

    @Test
    void successfulEditCommitsOnceAndReadsCannotMutateStoredCompounds() {
        AtomicReference<CompoundTag> stored =
                new AtomicReference<>(new CompoundTag());
        AtomicInteger saves = new AtomicInteger();
        AtomicInteger dirty = new AtomicInteger();
        PersistentDataJS pdata = new PersistentDataJS(stored::get, tag -> {
            stored.set(tag.copy());
            saves.incrementAndGet();
        }, dirty::incrementAndGet, () -> {});
        pdata.edit(tag -> {
            tag.putInt("mana", 7);
            CompoundTag child = new CompoundTag();
            child.putInt("value", 12);
            tag.put("child", child);
        });
        assertEquals(1, saves.get());
        assertEquals(1, dirty.get());
        assertEquals(7, pdata.getInt("mana"));
        ((CompoundTag) pdata.get("child")).putInt("value", 99);
        assertEquals(12, new PersistentDataJS(() -> pdata.getCompound("child"), tag -> {}).getInt("value"));
        assertEquals(1, dirty.get());
    }

    @Test
    void readOnlyEditRejectsBeforeCallingUserCode() {
        AtomicInteger callbacks = new AtomicInteger();
        PersistentDataJS mirror = PersistentDataJS.readOnly(CompoundTag::new);
        assertThrows(UnsupportedOperationException.class,
                () -> mirror.edit(tag -> callbacks.incrementAndGet()));
        assertEquals(0, callbacks.get());
    }

    @Test
    void readOnlyMirrorRejectsEveryWriteEntryWithoutChangingSource() {
        CompoundTag source = new CompoundTag();
        source.putInt("mana", 5);
        PersistentDataJS mirror = PersistentDataJS.readOnly(() -> source);

        assertThrows(UnsupportedOperationException.class, () -> mirror.putInt("mana", 9));
        assertThrows(UnsupportedOperationException.class, () -> mirror.edit(tag -> tag.putInt("mana", 9)));
        assertThrows(UnsupportedOperationException.class, mirror::markDirty);
        assertThrows(UnsupportedOperationException.class, mirror::sync);

        assertEquals(5, mirror.getInt("mana"));
    }

    /// Writes mark data dirty, `sync()` requests immediate synchronization, and reads trigger neither.
    @Test
    void writesFireDirtyMarkerButReadsAndExplicitSyncDoNot() {
        CompoundTag tag = new CompoundTag();
        AtomicInteger dirty = new AtomicInteger();
        AtomicInteger synced = new AtomicInteger();
        PersistentDataJS pdata = new PersistentDataJS(() -> tag, t -> {}, dirty::incrementAndGet, synced::incrementAndGet);

        pdata.putInt("mana", 7);
        assertEquals(1, dirty.get(), "a write must fire the dirty marker exactly once");
        assertEquals(0, synced.get(), "plain writes must not bypass the dirty queue");

        pdata.getInt("mana");
        assertEquals(7, pdata.get("mana"));
        assertNull(pdata.get("missing"));
        pdata.getString("missing");
        pdata.getBoolean("missing");
        pdata.getCompound("missing");
        pdata.contains("mana");
        pdata.copyTag();
        assertEquals(1, dirty.get(), "reads must not fire the dirty marker");
        assertEquals(0, synced.get(), "reads must not fire the syncer");

        pdata.edit(t -> t.putInt("hp", 3));
        assertEquals(2, dirty.get());
        pdata.clear();
        assertEquals(3, dirty.get());

        pdata.sync();
        assertEquals(1, synced.get(), "sync() must invoke the immediate-sync hook");
        assertEquals(3, dirty.get(), "sync() must not fire the dirty marker");
    }
}
