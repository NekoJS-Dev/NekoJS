package com.tkisor.nekojs.wrapper.pdata;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/// Preserves independent writes made through any wrapper for the same store during a batch edit.
final class PDataEdit {
    private PDataEdit() {}

    static CompoundTag prepare(Supplier<CompoundTag> read, Consumer<CompoundTag> editor) {
        // A getter may return a live mutable tag. Keep the comparison baseline private.
        CompoundTag before = read.get().copy();
        CompoundTag draft = before.copy();
        editor.accept(draft);
        CompoundTag latest = read.get();
        if (before.equals(latest)) return draft.copy();
        CompoundTag result = latest.copy();
        applyChanges(before, draft, result);
        return result;
    }

    private static void applyChanges(CompoundTag before, CompoundTag draft, CompoundTag result) {
        for (String key : PersistentDataJS.keys(before)) {
            if (!draft.contains(key)) result.remove(key);
        }
        for (String key : PersistentDataJS.keys(draft)) {
            Tag oldValue = before.get(key);
            Tag newValue = draft.get(key);
            if (Objects.equals(oldValue, newValue)) continue;
            if (newValue instanceof CompoundTag newChild && result.get(key) instanceof CompoundTag latestChild
                    && (oldValue == null || oldValue instanceof CompoundTag)) {
                // Both edits may have created this compound independently.
                var oldChild = oldValue instanceof CompoundTag child ? child : new CompoundTag();
                applyChanges(oldChild, newChild, latestChild);
            } else {
                result.put(key, newValue.copy());
            }
        }
    }
}
