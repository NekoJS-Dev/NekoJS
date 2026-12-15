package com.tkisor.nekojs.wrapper.pdata;

import com.tkisor.nekojs.api.data.NbtValue;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.EndTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/// Converts one detached tree per operation. No guest object is retained in persistent data.
final class PDataValues {
    private int remaining = NbtValue.MAX_NODES;

    private void visit(int depth) {
        if (depth > NbtValue.MAX_DEPTH || --remaining < 0) {
            throw new IllegalArgumentException("[NEKO-5368] PData value is cyclic, too deep or too large");
        }
    }

    static Tag encode(Object value, boolean requireList) {
        Tag tag = new PDataValues().write(value, 0);
        if (requireList && !(tag instanceof ListTag)) {
            throw new IllegalArgumentException("[NEKO-5368] putList expects an array or ListTag");
        }
        return tag;
    }

    private Tag write(Object value, int depth) {
        visit(depth);
        if (value instanceof Value guest) value = guest.as(Object.class);
        if (value instanceof EndTag || value == null || value instanceof Function<?, ?>) {
            throw new IllegalArgumentException("[NEKO-5368] PData cannot store null, undefined, functions or END tags");
        }
        if (value instanceof CompoundTag source) {
            CompoundTag copy = new CompoundTag();
            for (String key : PersistentDataJS.keys(source)) copy.put(key, write(source.get(key), depth + 1));
            return copy;
        }
        if (value instanceof ListTag source) {
            ListTag copy = new ListTag();
            for (Tag element : source) append(copy, write(element, depth + 1));
            return copy;
        }
        if (value instanceof Tag tag) return tag.copy();
        if (value instanceof String text) return StringTag.valueOf(text);
        if (value instanceof Boolean flag) return ByteTag.valueOf(flag);
        if (value instanceof Byte b) return ByteTag.valueOf(b);
        if (value instanceof Short s) return ShortTag.valueOf(s);
        if (value instanceof Integer i) return IntTag.valueOf(i);
        if (value instanceof Long l) return LongTag.valueOf(l);
        if (value instanceof Float f && Float.isFinite(f)) return FloatTag.valueOf(f);
        if (value instanceof Double d && Double.isFinite(d)) return DoubleTag.valueOf(d);
        if (value instanceof byte[] bytes) return new ByteArrayTag(bytes.clone());
        if (value instanceof int[] ints) return new IntArrayTag(ints.clone());
        if (value instanceof long[] longs) return new LongArrayTag(longs.clone());
        if (value instanceof Object[] array) value = Arrays.asList(array);
        if (value instanceof List<?> list) {
            ListTag result = new ListTag();
            for (Object element : list) append(result, write(element, depth + 1));
            return result;
        }
        if (value instanceof Map<?, ?> map) {
            CompoundTag result = new CompoundTag();
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("[NEKO-5368] PData object keys must be strings");
                }
                result.put(key, write(entry.getValue(), depth + 1));
            }
            return result;
        }
        throw new IllegalArgumentException("[NEKO-5368] Unsupported PData value: " + value.getClass().getName());
    }

    // Enforce the same list format on versions that also allow heterogeneous tags.
    private static void append(ListTag list, Tag element) {
        if ((!list.isEmpty() && list.get(0).getClass() != element.getClass())
                || !list.addTag(list.size(), element)) {
            throw new IllegalArgumentException("[NEKO-5368] PData list elements must have the same NBT type at index " + list.size());
        }
    }

    static List<?> readList(Tag tag) {
        Context context;
        try {
            context = Context.getCurrent();
        } catch (IllegalStateException noGuest) {
            context = null;
        }
        // Create actual JS arrays and records in the caller's realm, including own __proto__ keys.
        Value factory = context == null ? null : context.eval("js", """
                (array, target, key, value) => {
                    if (!target) return array ? [] : {};
                    Object.defineProperty(target, key, {value, writable:true, enumerable:true, configurable:true});
                }
                """);
        Object result = new PDataValues().read(tag instanceof ListTag ? tag : new ListTag(), 0, factory);
        return result instanceof Value guest ? guest.as(List.class) : (List<?>) result;
    }

    private Object read(Tag tag, int depth, Value factory) {
        visit(depth);
        if (tag instanceof Iterable<?> elements) {
            if (factory == null) {
                List<Object> result = new ArrayList<>();
                for (Object child : elements) result.add(read((Tag) child, depth + 1, null));
                return result;
            }
            Value array = factory.execute(true);
            int index = 0;
            for (Object child : elements) array.setArrayElement(index++, read((Tag) child, depth + 1, factory));
            return array;
        }
        if (tag instanceof CompoundTag compound) {
            if (factory == null) {
                Map<String, Object> result = new LinkedHashMap<>();
                for (String key : PersistentDataJS.keys(compound)) result.put(key, read(compound.get(key), depth + 1, null));
                return result;
            }
            Value record = factory.execute(false);
            for (String key : PersistentDataJS.keys(compound)) {
                factory.executeVoid(false, record, key, read(compound.get(key), depth + 1, factory));
            }
            return record;
        }
        return PersistentDataJS.unpack(tag);
    }
}
