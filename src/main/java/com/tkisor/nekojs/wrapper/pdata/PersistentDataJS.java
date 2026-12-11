// 26.x implementation; no version guard should appear in this file again. The 1.21.1 implementation is the
// file of the same name under versions/1.21.1/src, so changing this file's behavior means updating it too.
package com.tkisor.nekojs.wrapper.pdata;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class PersistentDataJS {
    private static final Runnable NO_OP = () -> {};
    private static final Consumer<CompoundTag> NO_OP_SAVER = tag -> {};

    private final Supplier<CompoundTag> getter;
    private final Consumer<CompoundTag> saver;
    private final Runnable dirtyMarker;
    private final Runnable syncer;
    private final boolean readOnly;

    public PersistentDataJS(Supplier<CompoundTag> getter, Consumer<CompoundTag> saver) {
        this(getter, saver, NO_OP, NO_OP, false);
    }

    public PersistentDataJS(Supplier<CompoundTag> getter, Consumer<CompoundTag> saver, Runnable dirtyMarker, Runnable syncer) {
        this(getter, saver, dirtyMarker, syncer, false);
    }

    public static PersistentDataJS readOnly(Supplier<CompoundTag> getter) {
        return new PersistentDataJS(getter, NO_OP_SAVER, NO_OP, NO_OP, true);
    }

    private PersistentDataJS(Supplier<CompoundTag> getter, Consumer<CompoundTag> saver, Runnable dirtyMarker, Runnable syncer, boolean readOnly) {
        this.getter = Objects.requireNonNull(getter);
        this.saver = Objects.requireNonNull(saver);
        this.dirtyMarker = dirtyMarker == null ? NO_OP : dirtyMarker;
        this.syncer = syncer == null ? NO_OP : syncer;
        this.readOnly = readOnly;
    }

    public boolean contains(String key) {
        return getTag().contains(key);
    }

    public PersistentDataJS remove(String key) {
        CompoundTag tag = writableTag();
        tag.remove(key);
        saveTag(tag);
        return this;
    }

    public byte getByte(String key) { return getTag().getByteOr(key, (byte) 0); }
    public short getShort(String key) { return getTag().getShortOr(key, (short) 0); }
    public int getInt(String key) { return getTag().getIntOr(key, 0); }
    public long getLong(String key) { return getTag().getLongOr(key, 0L); }
    public float getFloat(String key) { return getTag().getFloatOr(key, 0.0f); }
    public double getDouble(String key) { return getTag().getDoubleOr(key, 0.0); }
    public String getString(String key) { return getTag().getStringOr(key, ""); }
    public boolean getBoolean(String key) { return getTag().getBooleanOr(key, false); }
    public byte[] getByteArray(String key) { return getTag().getByteArray(key).map(a -> Arrays.copyOf(a, a.length)).orElse(new byte[0]); }
    public int[] getIntArray(String key) { return getTag().getIntArray(key).map(a -> Arrays.copyOf(a, a.length)).orElse(new int[0]); }
    public long[] getLongArray(String key) { return getTag().getLongArray(key).map(a -> Arrays.copyOf(a, a.length)).orElse(new long[0]); }
    public CompoundTag getCompound(String key) { return getTag().getCompound(key).orElseGet(CompoundTag::new).copy(); }

    public PersistentDataJS putByte(String key, byte value) { CompoundTag tag = writableTag(); tag.putByte(key, value); saveTag(tag); return this; }
    public PersistentDataJS putShort(String key, short value) { CompoundTag tag = writableTag(); tag.putShort(key, value); saveTag(tag); return this; }
    public PersistentDataJS putInt(String key, int value) { CompoundTag tag = writableTag(); tag.putInt(key, value); saveTag(tag); return this; }
    public PersistentDataJS putLong(String key, long value) { CompoundTag tag = writableTag(); tag.putLong(key, value); saveTag(tag); return this; }
    public PersistentDataJS putFloat(String key, float value) { CompoundTag tag = writableTag(); tag.putFloat(key, value); saveTag(tag); return this; }
    public PersistentDataJS putDouble(String key, double value) { CompoundTag tag = writableTag(); tag.putDouble(key, value); saveTag(tag); return this; }
    public PersistentDataJS putString(String key, String value) { CompoundTag tag = writableTag(); tag.putString(key, value); saveTag(tag); return this; }
    public PersistentDataJS putBoolean(String key, boolean value) { CompoundTag tag = writableTag(); tag.putBoolean(key, value); saveTag(tag); return this; }
    public PersistentDataJS putByteArray(String key, byte[] value) { CompoundTag tag = writableTag(); tag.putByteArray(key, Arrays.copyOf(value, value.length)); saveTag(tag); return this; }
    public PersistentDataJS putIntArray(String key, int[] value) { CompoundTag tag = writableTag(); tag.putIntArray(key, Arrays.copyOf(value, value.length)); saveTag(tag); return this; }
    public PersistentDataJS putLongArray(String key, long[] value) { CompoundTag tag = writableTag(); tag.putLongArray(key, Arrays.copyOf(value, value.length)); saveTag(tag); return this; }
    public PersistentDataJS putCompound(String key, CompoundTag value) { CompoundTag tag = writableTag(); tag.put(key, value.copy()); saveTag(tag); return this; }

    public CompoundTag copyTag() {
        return getTag().copy();
    }

    public PersistentDataJS replaceTag(CompoundTag tag) {
        saveTag(tag.copy());
        return this;
    }

    public PersistentDataJS merge(CompoundTag other) {
        CompoundTag tag = writableTag();
        tag.merge(other);
        saveTag(tag);
        return this;
    }

    public PersistentDataJS clear() {
        saveTag(new CompoundTag());
        return this;
    }

    public PersistentDataJS markDirty() {
        ensureWritable();
        dirtyMarker.run();
        return this;
    }

    public PersistentDataJS sync() {
        ensureWritable();
        syncer.run();
        return this;
    }

    /**
     * Batch edit transaction: runs several modifications on one copy and writes back once at the end, avoiding the
     * copy and write-back of a run of {@code putXxx} calls. Script example:
     * {@code entity.pdata.edit(tag => { tag.putInt("a",1); tag.putString("b","x"); })}
     */
    public PersistentDataJS edit(Consumer<CompoundTag> editor) {
        ensureWritable();
        CompoundTag tag = getTag().copy();
        editor.accept(tag);
        saveTag(tag);
        return this;
    }

    public Object get(String key) {
        CompoundTag tag = getTag();
        if (!tag.contains(key)) return null;

        Tag element = tag.get(key);
        if (element instanceof LongTag l) return l.longValue();
        if (element instanceof IntTag i) return i.intValue();
        if (element instanceof ByteTag b) return b.byteValue();
        if (element instanceof ShortTag s) return s.shortValue();
        if (element instanceof FloatTag f) return f.floatValue();
        if (element instanceof DoubleTag d) return d.doubleValue();
        if (element instanceof StringTag str) return str.value();
        if (element instanceof ByteArrayTag ba) { byte[] v = ba.getAsByteArray(); return Arrays.copyOf(v, v.length); }
        if (element instanceof IntArrayTag ia) { int[] v = ia.getAsIntArray(); return Arrays.copyOf(v, v.length); }
        if (element instanceof LongArrayTag la) { long[] v = la.getAsLongArray(); return Arrays.copyOf(v, v.length); }
        return element == null ? null : element.copy();
    }

    private CompoundTag getTag() {
        return getter.get();
    }

    private CompoundTag writableTag() {
        ensureWritable();
        return getter.get();
    }

    protected void ensureWritable() {
        if (readOnly) {
            throw new UnsupportedOperationException("[NEKO-4013] Client pdata mirror is read-only — client persistent data mirror is read-only");
        }
    }

    private void saveTag(CompoundTag tag) {
        ensureWritable();
        saver.accept(tag);
        dirtyMarker.run();
    }
}
