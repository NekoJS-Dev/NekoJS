package com.tkisor.nekojs.core.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageHandleResolver;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/// Process-level runtime holder connecting the stateless `StagesBinding` and
/// `StageHandleResolver` to the active `StageStore` and item-stage gate lookup.
///
/// Defaults to a standalone in-memory `StageStore` before server startup (and after
/// server teardown) so unit tests and pre-server evaluations work out-of-the-box without requiring
/// a running Minecraft server.
public final class StageRuntimeBridge {

    private static volatile StageStore activeStore = new StageStore(null, StagePlatformHooks.NOOP);
    private static volatile @Nullable Function<NekoId, List<String>> itemRequiredStagesLookup;

    static {
        installResolvers();
    }

    private StageRuntimeBridge() {
    }

    /// Ensures static initialization has registered resolvers into `StageHandleResolver`.
    public static void ensureInitialized() {
        // Static initializer wires StageHandleResolver; re-install defensively in case StageHandleResolver.reset() ran.
        installResolvers();
    }

    /// Returns the currently active `StageStore` (never `null`).
    public static StageStore store() {
        return activeStore;
    }

    /// Installs `store` as the active stage store.
    public static void install(StageStore store) {
        activeStore = Objects.requireNonNull(store, "store");
    }

    /// Installs both `store` and an item-required-stages lookup function.
    public static void install(
            StageStore store,
            @Nullable Function<NekoId, List<String>> itemStagesLookup) {
        activeStore = Objects.requireNonNull(store, "store");
        setItemRequiredStagesLookup(itemStagesLookup);
    }

    /// Uninstalls `expected` if it is still the active store, replacing it with a fresh
    /// in-memory `StageStore` and clearing the installed item-stage lookup.
    public static void uninstall(@Nullable StageStore expected) {
        if (expected != null && activeStore == expected) {
            activeStore = new StageStore(null, StagePlatformHooks.NOOP);
            itemRequiredStagesLookup = null;
        }
    }

    /// Resets the active store to a fresh in-memory `StageStore` and clears the item-stage lookup.
    public static void reset() {
        activeStore = new StageStore(null, StagePlatformHooks.NOOP);
        itemRequiredStagesLookup = null;
    }

    /// Installs or clears the function resolving required stage names for an item identifier.
    public static void setItemRequiredStagesLookup(@Nullable Function<NekoId, List<String>> lookup) {
        itemRequiredStagesLookup = lookup;
    }

    /// Returns the active item-stage lookup function, or `null` when none is installed.
    public static @Nullable Function<NekoId, List<String>> itemRequiredStagesLookup() {
        return itemRequiredStagesLookup;
    }

    /// Returns an immutable list of stages required for `itemId`, querying the installed lookup
    /// when present and falling back to `ClientStageMirror.SHARED` only when no lookup is installed.
    public static List<String> requiredStagesForItem(NekoId itemId) {
        Objects.requireNonNull(itemId, "itemId");
        Function<NekoId, List<String>> lookup = itemRequiredStagesLookup;
        if (lookup != null) {
            List<String> resolved = lookup.apply(itemId);
            return resolved == null ? List.of() : resolved;
        }
        return ClientStageMirror.SHARED.requiredStagesForItem(itemId);
    }

    private static void installResolvers() {
        StageHandleResolver.install(
                ref -> activeStore.playerHandle(ref),
                () -> activeStore.serverHandle()
        );
    }
}
