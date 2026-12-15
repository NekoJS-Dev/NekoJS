package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/// One round of script declarations, independent of the loaded loot table cache.
public final class LootTableEdits {
    private static final AtomicReference<LootTableEdits> CURRENT = new AtomicReference<>(new LootTableEdits());

    final Map<Identifier, JsonObject> replacements = new ConcurrentHashMap<>();
    final Set<Identifier> removals = ConcurrentHashMap.newKeySet();

    private LootTableEdits() {}

    static LootTableEdits current() {
        return CURRENT.get();
    }

    boolean hasEdits() {
        return !replacements.isEmpty() || !removals.isEmpty();
    }

    /// Starts a fresh round even when no listeners remain. Returns whether the
    /// previous round had edits that the loader must undo by reloading.
    public static boolean collect(Consumer<LootTableEventJS> dispatch) {
        LootTableEdits next = new LootTableEdits();
        LootTableEdits previous = CURRENT.getAndSet(next);
        try {
            dispatch.accept(new LootTableEventJS(next));
        } catch (RuntimeException | Error failure) {
            CURRENT.compareAndSet(next, previous);
            throw failure;
        }
        return previous.hasEdits();
    }
}
