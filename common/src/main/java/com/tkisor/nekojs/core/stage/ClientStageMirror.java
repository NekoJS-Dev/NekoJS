package com.tkisor.nekojs.core.stage;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StableStageChangeEvent;
import com.tkisor.nekojs.api.stage.StageEvents;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.core.stage.StageBucket.NormalizedStages;
import com.tkisor.nekojs.core.stage.StagePlatformHooks.ReplacementChange;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;

/// Mirrors server and local player stages plus item and recipe visibility. Client scripts,
/// recipe viewers and tooltips use {@link #SHARED}.
public final class ClientStageMirror {

    /// Process-wide client stage mirror cleared on disconnect or world unload.
    public static final ClientStageMirror SHARED = new ClientStageMirror();

    private record VisibilitySnapshot(
            Set<NekoId> hiddenItems,
            Set<NekoId> hiddenRecipes,
            Map<NekoId, String> lockedItemNames,
            Map<NekoId, List<String>> itemRequiredStages,
            @Nullable Map<NekoId, List<String>> itemMissingStages) {
        static final VisibilitySnapshot EMPTY =
                new VisibilitySnapshot(Set.of(), Set.of(), Map.of(), Map.of(), Map.of());
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final StageBucket playerBucket = new StageBucket();
    private final StageBucket serverBucket = new StageBucket();

    private volatile VisibilitySnapshot visibility = VisibilitySnapshot.EMPTY;
    private volatile String localPlayerUuid = "";
    private volatile String localPlayerName = "";

    private volatile @Nullable Runnable primaryViewerRefreshListener;
    private final List<Runnable> additionalViewerRefreshListeners = new CopyOnWriteArrayList<>();

    private final StageReadView playerReadView = createReadView(playerBucket);
    private final StageReadView serverReadView = createReadView(serverBucket);

    /// Creates an isolated client stage mirror for unit tests; production code uses {@link #SHARED}.
    public ClientStageMirror() {
    }

    /// Returns a read-only view of the local client player's synchronized stages.
    public StageReadView playerView() {
        return playerReadView;
    }

    /// Returns a read-only view of the client's synchronized server stages.
    public StageReadView serverView() {
        return serverReadView;
    }

    /// Records the local client player's identity used when constructing client stage change events.
    public void setLocalPlayer(@Nullable String playerUuid, @Nullable String playerName) {
        this.localPlayerUuid = playerUuid == null ? "" : playerUuid.trim();
        this.localPlayerName = playerName == null ? "" : playerName;
    }

    /// Registers or clears the primary recipe-viewer refresh callback invoked on stage/visibility updates.
    public void setViewerRefreshListener(@Nullable Runnable viewerRefreshListener) {
        this.primaryViewerRefreshListener = viewerRefreshListener;
    }

    /// Adds an additional recipe-viewer or UI refresh listener.
    public void addViewerRefreshListener(Runnable listener) {
        additionalViewerRefreshListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /// Removes a previously added viewer refresh listener.
    public void removeViewerRefreshListener(Runnable listener) {
        additionalViewerRefreshListeners.remove(listener);
    }

    /// Returns an immutable set of item IDs currently hidden from recipe viewers on the client.
    public Set<NekoId> hiddenItems() {
        return visibility.hiddenItems();
    }

    /// Checks whether `itemId` is currently hidden from recipe viewers on the client.
    public boolean isItemHidden(@Nullable NekoId itemId) {
        return itemId != null && visibility.hiddenItems().contains(itemId);
    }

    /// Returns an immutable set of recipe IDs currently hidden from recipe viewers on the client.
    public Set<NekoId> hiddenRecipes() {
        return visibility.hiddenRecipes();
    }

    /// Checks whether `recipeId` is currently hidden from recipe viewers on the client.
    public boolean isRecipeHidden(@Nullable NekoId recipeId) {
        return recipeId != null && visibility.hiddenRecipes().contains(recipeId);
    }

    /// Returns an immutable map of locked item IDs to obfuscated/locked display names.
    public Map<NekoId, String> lockedItemNames() {
        return visibility.lockedItemNames();
    }

    /// Returns the custom locked display name for `itemId`, or `null` if not masked.
    public @Nullable String lockedItemName(@Nullable NekoId itemId) {
        return itemId == null ? null : visibility.lockedItemNames().get(itemId);
    }

    /// Returns an immutable map of item IDs to required stage names synced to the client.
    public Map<NekoId, List<String>> itemRequiredStages() {
        return visibility.itemRequiredStages();
    }

    /// Returns required stages synced for `itemId`, or an empty list if none.
    public List<String> requiredStagesForItem(@Nullable NekoId itemId) {
        return itemId == null ? List.of() : visibility.itemRequiredStages().getOrDefault(itemId, List.of());
    }

    /// Returns the unmet requirements from the same scope evaluation as client visibility.
    public List<String> missingStagesForItem(@Nullable NekoId itemId) {
        if (itemId == null) return List.of();
        var snapshot = visibility;
        if (snapshot.itemMissingStages() != null) {
            return snapshot.itemMissingStages().getOrDefault(itemId, List.of());
        }
        // Direct name-only snapshots have no scope information.
        return snapshot.itemRequiredStages().getOrDefault(itemId, List.of()).stream()
                .filter(stage -> !playerView().has(stage) && !serverView().has(stage)).toList();
    }

    /// Atomically updates hidden items, hidden recipes, and locked item display names from a
    /// client gate visibility packet and notifies viewer refresh listeners once.
    public void applyVisibilitySnapshot(
            @Nullable Collection<NekoId> nextHiddenItems,
            @Nullable Collection<NekoId> nextHiddenRecipes,
            @Nullable Map<NekoId, String> nextLockedItemNames) {
        applyVisibilitySnapshot(nextHiddenItems, nextHiddenRecipes, nextLockedItemNames, null);
    }

    /// Atomically updates hidden items, hidden recipes, locked item display names, and optional
    /// item stage requirements, then notifies viewer refresh listeners once.
    public void applyVisibilitySnapshot(
            @Nullable Collection<NekoId> nextHiddenItems,
            @Nullable Collection<NekoId> nextHiddenRecipes,
            @Nullable Map<NekoId, String> nextLockedItemNames,
            @Nullable Map<NekoId, List<String>> nextItemStages) {
        applyVisibilitySnapshot(nextHiddenItems, nextHiddenRecipes, nextLockedItemNames, nextItemStages, null);
    }

    /// Installs both the complete requirements and the subset currently blocking an item.
    public void applyVisibilitySnapshot(
            @Nullable Collection<NekoId> nextHiddenItems,
            @Nullable Collection<NekoId> nextHiddenRecipes,
            @Nullable Map<NekoId, String> nextLockedItemNames,
            @Nullable Map<NekoId, List<String>> nextItemStages,
            @Nullable Map<NekoId, List<String>> nextMissingStages) {
        Set<NekoId> hiddenItems = copyValidatedIds(nextHiddenItems, "Hidden item ID");
        Set<NekoId> hiddenRecipes = copyValidatedIds(nextHiddenRecipes, "Hidden recipe ID");
        Map<NekoId, String> lockedNames = copyValidatedLockedNames(nextLockedItemNames);
        Map<NekoId, List<String>> itemStages = nextItemStages == null
                ? null
                : copyValidatedItemStages(nextItemStages);
        var missingStages = nextMissingStages == null ? null : copyValidatedItemStages(nextMissingStages);

        lock.lock();
        try {
            Map<NekoId, List<String>> effectiveItemStages =
                    itemStages != null ? itemStages : visibility.itemRequiredStages();
            this.visibility = new VisibilitySnapshot(
                    hiddenItems, hiddenRecipes, lockedNames, effectiveItemStages,
                    itemStages != null ? missingStages : visibility.itemMissingStages());
        } finally {
            lock.unlock();
        }
        notifyViewerRefresh();
    }

    /// Applies a full authoritative snapshot of both player and server stages (for example on login
    /// or full resync) and triggers viewer refresh.
    public void applyFullSnapshot(
            @Nullable Set<String> playerPerm,
            @Nullable Map<String, Long> playerTemp,
            @Nullable Set<String> serverPerm,
            @Nullable Map<String, Long> serverTemp) {
        applyFullSnapshot(playerPerm, playerTemp, serverPerm, serverTemp, false);
    }

    /// Applies a full authoritative snapshot of both player and server stages; when `stateOnly` is
    /// `true`, client stage change events are suppressed.
    public void applyFullSnapshot(
            @Nullable Set<String> playerPerm,
            @Nullable Map<String, Long> playerTemp,
            @Nullable Set<String> serverPerm,
            @Nullable Map<String, Long> serverTemp,
            boolean stateOnly) {
        NormalizedStages nextPlayer = StageBucket.normalize(playerPerm, playerTemp);
        NormalizedStages nextServer = StageBucket.normalize(serverPerm, serverTemp);
        List<StableStageChangeEvent> removed = new ArrayList<>();
        List<StableStageChangeEvent> added = new ArrayList<>();
        lock.lock();
        try {
            if (stateOnly) {
                playerBucket.replaceWith(nextPlayer.permanent(), nextPlayer.temporary());
                serverBucket.replaceWith(nextServer.permanent(), nextServer.temporary());
            } else {
                replaceScopeSnapshot("player", playerBucket, nextPlayer, removed, added);
                replaceScopeSnapshot("server", serverBucket, nextServer, removed, added);
            }
        } finally {
            lock.unlock();
        }
        for (StableStageChangeEvent event : removed) {
            StageEvents.CLIENT_REMOVED.post(event, event.getStage());
        }
        for (StableStageChangeEvent event : added) {
            StageEvents.CLIENT_ADDED.post(event, event.getStage());
        }
        notifyViewerRefresh();
    }

    private void replaceScopeSnapshot(
            String scope,
            StageBucket bucket,
            NormalizedStages next,
            List<StableStageChangeEvent> removed,
            List<StableStageChangeEvent> added) {
        List<ReplacementChange> changes = bucket.diffReplacement(next.permanent(), next.temporary());
        bucket.replaceWith(next.permanent(), next.temporary());
        for (ReplacementChange change : changes) {
            StableStageChangeEvent event = buildClientEvent(
                    scope, change.stage(), change.temporary(), change.remainingTicks(), "replace");
            if (change.removed()) {
                removed.add(event);
            } else {
                added.add(event);
            }
        }
    }

    /// Applies a player-scoped stage delta (`"add"`, `"remove"`, `"clear"`, or `"replace"`).
    public void applyPlayerDelta(String action, @Nullable String stage, long remainingTicks) {
        applyDelta("player", action, stage, remainingTicks, null, null);
    }

    /// Applies a server-scoped stage delta (`"add"`, `"remove"`, `"clear"`, or `"replace"`).
    public void applyServerDelta(
            String action,
            @Nullable String stage,
            long remainingTicks,
            @Nullable Set<String> fullServerPermanent,
            @Nullable Map<String, Long> fullServerTemporary) {
        applyDelta("server", action, stage, remainingTicks, fullServerPermanent, fullServerTemporary);
    }

    /// Applies a stage delta for `scope` (`"player"` or `"server"`), posting
    /// {@link StageEvents#CLIENT_ADDED} / {@link StageEvents#CLIENT_REMOVED} with `stage` as the
    /// dispatch key and notifying registered viewer refresh listeners whenever state changes.
    public void applyDelta(
            String scope,
            String action,
            @Nullable String stage,
            long remainingTicks,
            @Nullable Set<String> fullPermanent,
            @Nullable Map<String, Long> fullTemporary) {
        Objects.requireNonNull(action, "action");
        String canonicalScope = requireScope(scope);
        StageBucket bucket = bucketForScope(canonicalScope);
        String normalizedAction = action.trim().toLowerCase(Locale.ROOT);

        switch (normalizedAction) {
            case "add" -> {
                String key = StageStore.validateStageName(stage);
                boolean changed;
                boolean temporary;
                long effectiveTicks;

                lock.lock();
                try {
                    if (remainingTicks > 0L) {
                        changed = bucket.addTemporary(key, remainingTicks);
                        temporary = changed;
                        effectiveTicks = changed ? remainingTicks : -1L;
                    } else {
                        changed = bucket.addPermanent(key);
                        temporary = false;
                        effectiveTicks = -1L;
                    }
                } finally {
                    lock.unlock();
                }

                if (changed) {
                    StableStageChangeEvent event =
                            buildClientEvent(canonicalScope, key, temporary, effectiveTicks, "manual");
                    StageEvents.CLIENT_ADDED.post(event, key);
                    notifyViewerRefresh();
                }
            }
            case "remove", "expire" -> {
                String key = StageStore.validateStageName(stage);
                ReplacementChange removed;

                lock.lock();
                try {
                    removed = bucket.remove(key);
                } finally {
                    lock.unlock();
                }

                if (removed != null) {
                    StableStageChangeEvent event = buildClientEvent(
                            canonicalScope,
                            key,
                            removed.temporary(),
                            0L,
                            "expire".equals(normalizedAction) ? "expired" : "manual");
                    StageEvents.CLIENT_REMOVED.post(event, key);
                    notifyViewerRefresh();
                }
            }
            case "clear" -> {
                List<ReplacementChange> cleared;
                lock.lock();
                try {
                    cleared = bucket.drainAll();
                } finally {
                    lock.unlock();
                }

                if (!cleared.isEmpty()) {
                    for (ReplacementChange entry : cleared) {
                        StableStageChangeEvent event = buildClientEvent(
                                canonicalScope, entry.stage(), entry.temporary(), 0L, "clear");
                        StageEvents.CLIENT_REMOVED.post(event, entry.stage());
                    }
                    notifyViewerRefresh();
                }
            }
            case "replace" -> applyReplacement(canonicalScope, fullPermanent, fullTemporary, null);
            default -> throw new IllegalArgumentException(
                    "[NEKO-4070] Unknown client stage delta action: " + action);
        }
    }

    /// Replaces the mirrored stages for `scope` (`"player"` or `"server"`), firing change events
    /// and viewer refresh notifications only when the bucket state actually changes.
    public void applyReplacement(
            String scope,
            @Nullable Set<String> fullPermanent,
            @Nullable Map<String, Long> fullTemporary,
            @Nullable List<ReplacementChange> changes) {
        String canonicalScope = requireScope(scope);
        StageBucket bucket = bucketForScope(canonicalScope);
        NormalizedStages normalized = StageBucket.normalize(fullPermanent, fullTemporary);
        List<ReplacementChange> events;
        boolean stateChanged;

        lock.lock();
        try {
            stateChanged = !bucket.matches(normalized.permanent(), normalized.temporary());
            if (!stateChanged) {
                return;
            }
            events = changes == null
                    ? bucket.diffReplacement(normalized.permanent(), normalized.temporary())
                    : changes;
            bucket.replaceWith(normalized.permanent(), normalized.temporary());
        } finally {
            lock.unlock();
        }

        for (ReplacementChange change : events) {
            StableStageChangeEvent event = buildClientEvent(
                    canonicalScope, change.stage(), change.temporary(), change.remainingTicks(), "replace");
            if (change.removed()) {
                StageEvents.CLIENT_REMOVED.post(event, change.stage());
            } else {
                StageEvents.CLIENT_ADDED.post(event, change.stage());
            }
        }
        notifyViewerRefresh();
    }

    /// Decrements client-side temporary stage timers down to `1L` for HUD display while awaiting
    /// the server's authoritative expiration delta.
    public void tickClient() {
        lock.lock();
        try {
            playerBucket.decrementToFloorOne();
            serverBucket.decrementToFloorOne();
        } finally {
            lock.unlock();
        }
    }

    /// Clears all mirrored stages and locked item/recipe visibility state on client disconnect or
    /// world unload while preserving registered viewer refresh listeners.
    public void clear() {
        lock.lock();
        try {
            playerBucket.clear();
            serverBucket.clear();
            visibility = VisibilitySnapshot.EMPTY;
            localPlayerUuid = "";
            localPlayerName = "";
        } finally {
            lock.unlock();
        }
    }

    /// Triggers all registered recipe-viewer refresh callbacks safely.
    public void notifyViewerRefresh() {
        Runnable primary = this.primaryViewerRefreshListener;
        if (primary != null) {
            runViewerListenerSafely(primary);
        }
        for (Runnable listener : additionalViewerRefreshListeners) {
            runViewerListenerSafely(listener);
        }
    }

    private StageReadView createReadView(StageBucket bucket) {
        return new StageReadView() {
            @Override
            public boolean has(String stage) {
                if (stage == null || stage.isBlank()) {
                    return false;
                }
                return bucket.has(stage.trim());
            }

            @Override
            public List<String> getAll() {
                return bucket.snapshotAll();
            }

            @Override
            public long remainingTicks(String stage) {
                if (stage == null || stage.isBlank()) {
                    return 0L;
                }
                return bucket.remainingTicks(stage.trim());
            }
        };
    }

    private StageBucket bucketForScope(String canonicalScope) {
        return "server".equals(canonicalScope) ? serverBucket : playerBucket;
    }

    private static String requireScope(@Nullable String scope) {
        if (scope != null) {
            String trimmed = scope.trim();
            if ("server".equalsIgnoreCase(trimmed)) {
                return "server";
            }
            if ("player".equalsIgnoreCase(trimmed)) {
                return "player";
            }
        }
        throw new IllegalArgumentException(
                "[NEKO-4070] Stage scope must be 'player' or 'server', got: " + scope);
    }

    private static Set<NekoId> copyValidatedIds(@Nullable Collection<NekoId> ids, String label) {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        Set<NekoId> copy = new LinkedHashSet<>(ids.size());
        for (NekoId id : ids) {
            if (id == null) {
                throw new IllegalArgumentException("[NEKO-4070] " + label + " must not be null");
            }
            copy.add(id);
        }
        return Collections.unmodifiableSet(copy);
    }

    private static Map<NekoId, String> copyValidatedLockedNames(@Nullable Map<NekoId, String> names) {
        if (names == null || names.isEmpty()) {
            return Map.of();
        }
        Map<NekoId, String> copy = new LinkedHashMap<>(names.size());
        for (Map.Entry<NekoId, String> entry : names.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException(
                        "[NEKO-4070] Locked item name entry must not contain null key or value");
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<NekoId, List<String>> copyValidatedItemStages(Map<NekoId, List<String>> itemStages) {
        if (itemStages.isEmpty()) {
            return Map.of();
        }
        Map<NekoId, List<String>> copy = new LinkedHashMap<>(itemStages.size());
        for (Map.Entry<NekoId, List<String>> entry : itemStages.entrySet()) {
            NekoId key = entry.getKey();
            List<String> stages = entry.getValue();
            if (key == null || stages == null) {
                throw new IllegalArgumentException(
                        "[NEKO-4070] Item stage requirement entry must not contain null key or value");
            }
            if (stages.isEmpty()) {
                continue;
            }
            List<String> validated = new ArrayList<>(stages.size());
            for (String stage : stages) {
                validated.add(StageStore.validateStageName(stage));
            }
            copy.put(key, Collections.unmodifiableList(validated));
        }
        return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
    }

    private static void runViewerListenerSafely(Runnable listener) {
        try {
            listener.run();
        } catch (Exception e) {
            NekoJS.LOGGER.error("[NEKO-4073] Client stage viewer refresh listener failed", e);
        }
    }

    private StableStageChangeEvent buildClientEvent(
            String scope, String stage, boolean temporary, long remainingTicks, String reason) {
        if ("server".equals(scope)) {
            return StableStageChangeEvent.forClient(
                    scope, stage, "", "", temporary, remainingTicks, reason, serverView());
        }
        return StableStageChangeEvent.forClient(
                scope, stage, localPlayerUuid, localPlayerName, temporary, remainingTicks, reason, playerView());
    }
}
