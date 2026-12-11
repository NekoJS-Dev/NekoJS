package com.tkisor.nekojs.core.stage.gate;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageScope;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/// Registry of inline recipe stage gates declared during `ServerEvents.recipes` via
/// `recipe.stage(stage, scope)` and `event.stage(filter, stage, scope)`.
///
/// Entries are keyed by `NekoId` recipe identifier so subsequent `rekey(oldId, newId)` calls
/// preserve the stage requirement under the final recipe ID. Registered `onUpdated` callbacks
/// are notified whenever inline recipe gates change or when `notifyUpdated()` is invoked.
public final class InlineRecipeStageRegistry {

    /// Process-wide shared inline recipe stage registry for server recipe reloads.
    public static final InlineRecipeStageRegistry SHARED = new InlineRecipeStageRegistry();

    private static final ThreadLocal<InlineRecipeStageRegistry> DRAFT = new ThreadLocal<>();

    /// Returns the thread-local draft registry when inside `withDraft`, or `SHARED` otherwise.
    public static InlineRecipeStageRegistry current() {
        InlineRecipeStageRegistry draft = DRAFT.get();
        return draft == null ? SHARED : draft;
    }

    /// Executes `action` with `draft` bound as the thread-local current registry.
    public static <T> T withDraft(InlineRecipeStageRegistry draft, Supplier<T> action) {
        InlineRecipeStageRegistry previous = DRAFT.get();
        DRAFT.set(Objects.requireNonNull(draft, "draft"));
        try {
            return action.get();
        } finally {
            if (previous == null) {
                DRAFT.remove();
            } else {
                DRAFT.set(previous);
            }
        }
    }

    /// Atomically replaces all recorded entries with `snapshot`, optionally notifying listeners
    /// (coalesced if currently inside a `runBatch` block).
    public void replaceSnapshot(Map<NekoId, InlineEntry> snapshot, boolean notify) {
        Objects.requireNonNull(snapshot, "snapshot");
        Map<NekoId, InlineEntry> validated = new LinkedHashMap<>(snapshot.size());
        for (Map.Entry<NekoId, InlineEntry> e : snapshot.entrySet()) {
            NekoId key = Objects.requireNonNull(e.getKey(), "recipeId");
            InlineEntry value = Objects.requireNonNull(e.getValue(), "entry");
            validated.put(key, value);
        }
        boolean shouldNotify;
        synchronized (lock) {
            entries.clear();
            entries.putAll(validated);
            shouldNotify = notify && markChangedLocked(true);
        }
        if (shouldNotify) {
            fireListeners();
        }
    }

    /// Immutable inline recipe stage entry recorded during recipe script execution.
    public record InlineEntry(NekoId recipeId, String stage, StageScope scope) {
        public InlineEntry {
            Objects.requireNonNull(recipeId, "recipeId");
            if (stage == null || stage.isBlank()) {
                throw new IllegalArgumentException(
                        "[NEKO-4070] Inline recipe stage name must not be blank for recipe " + recipeId);
            }
            stage = stage.trim();
            Objects.requireNonNull(scope, "scope");
        }
    }

    private final Object lock = new Object();
    private final Map<NekoId, InlineEntry> entries = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private int batchDepth = 0;
    private boolean dirtyInBatch = false;

    /// Clears all recorded inline recipe stage entries and notifies registered listeners.
    public void clear() {
        boolean shouldNotify;
        synchronized (lock) {
            boolean hadEntries = !entries.isEmpty();
            entries.clear();
            shouldNotify = markChangedLocked(hadEntries);
        }
        if (shouldNotify) {
            fireListeners();
        }
    }

    /// Records or replaces an inline stage gate for `recipeId` using `StageScope.PLAYER`.
    public void put(NekoId recipeId, String stage) {
        put(recipeId, stage, StageScope.PLAYER);
    }

    /// Records or replaces an inline stage gate for `recipeId`.
    public void put(NekoId recipeId, String stage, StageScope scope) {
        InlineEntry entry = new InlineEntry(recipeId, stage, scope);
        boolean shouldNotify;
        synchronized (lock) {
            InlineEntry previous = entries.put(entry.recipeId(), entry);
            shouldNotify = markChangedLocked(!entry.equals(previous));
        }
        if (shouldNotify) {
            fireListeners();
        }
    }

    /// Moves any inline stage gate registered under `oldId` to `newId`.
    /// If `oldId` has no inline stage gate or equals `newId`, this method is a no-op.
    public void rekey(NekoId oldId, NekoId newId) {
        Objects.requireNonNull(oldId, "oldId");
        Objects.requireNonNull(newId, "newId");
        if (oldId.equals(newId)) {
            return;
        }
        boolean shouldNotify;
        synchronized (lock) {
            InlineEntry existing = entries.remove(oldId);
            if (existing != null) {
                entries.put(newId, new InlineEntry(newId, existing.stage(), existing.scope()));
            }
            shouldNotify = markChangedLocked(existing != null);
        }
        if (shouldNotify) {
            fireListeners();
        }
    }

    /// Removes any inline stage gate registered for `recipeId`.
    public boolean remove(NekoId recipeId) {
        Objects.requireNonNull(recipeId, "recipeId");
        boolean removed;
        boolean shouldNotify;
        synchronized (lock) {
            removed = entries.remove(recipeId) != null;
            shouldNotify = markChangedLocked(removed);
        }
        if (shouldNotify) {
            fireListeners();
        }
        return removed;
    }

    /// Returns the inline entry for `recipeId`, or `null` if none is registered.
    public @Nullable InlineEntry get(NekoId recipeId) {
        Objects.requireNonNull(recipeId, "recipeId");
        synchronized (lock) {
            return entries.get(recipeId);
        }
    }

    /// Returns the number of registered inline recipe stage gates.
    public int size() {
        synchronized (lock) {
            return entries.size();
        }
    }

    /// Returns `true` when no inline recipe stage gates are registered.
    public boolean isEmpty() {
        synchronized (lock) {
            return entries.isEmpty();
        }
    }

    /// Returns an immutable insertion-ordered snapshot of all registered inline recipe stage gates.
    public Map<NekoId, InlineEntry> snapshot() {
        synchronized (lock) {
            if (entries.isEmpty()) {
                return Map.of();
            }
            return Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
    }

    /// Executes `batchAction` while coalescing listener notifications into a single callback
    /// invocation once the outermost batch finishes.
    public void runBatch(Runnable batchAction) {
        Objects.requireNonNull(batchAction, "batchAction");
        synchronized (lock) {
            batchDepth++;
        }
        boolean shouldNotify = false;
        try {
            batchAction.run();
        } finally {
            synchronized (lock) {
                batchDepth--;
                if (batchDepth == 0 && dirtyInBatch) {
                    dirtyInBatch = false;
                    shouldNotify = true;
                }
            }
            if (shouldNotify) {
                fireListeners();
            }
        }
    }

    /// Registers a callback invoked whenever the inline recipe stage snapshot is updated.
    public void onUpdated(Runnable listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /// Unregisters a previously added update listener.
    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /// Explicitly notifies all registered update listeners.
    public void notifyUpdated() {
        fireListeners();
    }

    private boolean markChangedLocked(boolean changed) {
        if (!changed) {
            return false;
        }
        if (batchDepth > 0) {
            dirtyInBatch = true;
            return false;
        }
        return true;
    }

    private void fireListeners() {
        for (Runnable listener : listeners) {
            listener.run();
        }
    }
}
