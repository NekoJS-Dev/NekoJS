package com.tkisor.nekojs.core.stage;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.stage.StableStageChangeEvent;
import com.tkisor.nekojs.api.stage.StageDefinition;
import com.tkisor.nekojs.api.stage.StageEvents;
import com.tkisor.nekojs.api.stage.StageHandle;
import com.tkisor.nekojs.api.stage.StageNotifyOptions;
import com.tkisor.nekojs.api.stage.StagePlayerRef;
import com.tkisor.nekojs.api.stage.StageTickContext;
import com.tkisor.nekojs.core.stage.StagePlatformHooks.ReplacementChange;
import com.tkisor.nekojs.script.ScriptManager;
import graal.graalvm.polyglot.Context;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/// Thread-safe runtime stage store managing permanent and temporary stages for the server and
/// individual players (including lazy disk loading for offline players), active
/// {@link StageDefinition} metadata/callbacks, per-tick temporary countdowns, event publication,
/// and platform delta synchronization.
///
/// When `worldStageDir` is `null`, the store operates purely in memory for standalone unit tests
/// and pre-world-load evaluation.
public final class StageStore {

    /// Maximum permitted character length of a stage identifier.
    public static final int MAX_STAGE_NAME_LENGTH = 256;

    /// Immutable point-in-time snapshot of permanent and temporary stages for a single scope.
    public record StageSnapshot(Set<String> permanent, Map<String, Long> temporary) {
    }

    private record DefinitionTable(Map<String, StageDefinition> byName, boolean anyEveryTick) {
        static final DefinitionTable EMPTY = new DefinitionTable(Map.of(), false);
    }

    private record FullSnapshot(
            Set<String> playerPermanent,
            Map<String, Long> playerTemporary,
            Set<String> serverPermanent,
            Map<String, Long> serverTemporary) {
    }

    private final @Nullable Path worldStageDir;
    private final ReentrantLock lock = new ReentrantLock();
    private final StageBucket serverBucket = new StageBucket();
    private final Map<String, PlayerStageBucket> playerBuckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> playerLoadLocks = new ConcurrentHashMap<>();
    private final StageHandle serverHandleInstance = new ServerStageHandle();

    private volatile StagePlatformHooks hooks;
    private volatile DefinitionTable definitionTable = DefinitionTable.EMPTY;

    /// Creates an in-memory stage store with {@link StagePlatformHooks#NOOP}.
    public StageStore() {
        this(null, StagePlatformHooks.NOOP);
    }

    /// Creates a stage store bound to `worldStageDir` with {@link StagePlatformHooks#NOOP}.
    public StageStore(@Nullable Path worldStageDir) {
        this(worldStageDir, StagePlatformHooks.NOOP);
    }

    /// Creates a stage store bound to `worldStageDir` and `hooks`.
    /// When `worldStageDir` is non-null, existing `server.json` stage data is loaded immediately
    /// and validated (throwing `[NEKO-4072]` if corrupt).
    public StageStore(@Nullable Path worldStageDir, @Nullable StagePlatformHooks hooks) {
        this.worldStageDir = worldStageDir;
        this.hooks = hooks != null ? hooks : StagePlatformHooks.NOOP;
        if (worldStageDir != null) {
            StagePersistence.StageData serverData = StagePersistence.readServer(worldStageDir);
            serverBucket.loadFrom(serverData.permanent(), serverData.temporary());
        }
    }

    /// Validates a stage identifier and returns its trimmed form.
    ///
    /// @throws IllegalArgumentException (`[NEKO-4070]`) when null, blank, or longer than 256 chars
    public static String validateStageName(@Nullable String stage) {
        if (stage == null || stage.isBlank()) {
            throw new IllegalArgumentException(
                    "[NEKO-4070] Stage name must not be blank or exceed 256 chars");
        }
        String trimmed = stage.trim();
        if (trimmed.length() > MAX_STAGE_NAME_LENGTH) {
            throw new IllegalArgumentException(
                    "[NEKO-4070] Stage name must not be blank or exceed 256 chars");
        }
        return trimmed;
    }

    /// Returns the bound world stage directory, or `null` when operating purely in memory.
    public @Nullable Path worldStageDir() {
        return worldStageDir;
    }

    /// Returns the active platform synchronization and notification hooks.
    public StagePlatformHooks hooks() {
        return hooks;
    }

    /// Updates the active platform hooks (null resets to {@link StagePlatformHooks#NOOP}).
    public void setHooks(@Nullable StagePlatformHooks hooks) {
        this.hooks = hooks != null ? hooks : StagePlatformHooks.NOOP;
    }

    /// Atomically replaces the active customized {@link StageDefinition} map on script reload.
    public void setDefinitions(@Nullable Map<String, StageDefinition> nextDefinitions) {
        setDefinitions(nextDefinitions == null ? null : nextDefinitions.values());
    }

    /// Convenience overload accepting a collection of {@link StageDefinition}s.
    public void setDefinitions(@Nullable Collection<StageDefinition> nextDefinitions) {
        if (nextDefinitions == null || nextDefinitions.isEmpty()) {
            this.definitionTable = DefinitionTable.EMPTY;
            return;
        }
        Map<String, StageDefinition> copy = new LinkedHashMap<>(nextDefinitions.size());
        boolean hasTick = false;
        for (StageDefinition def : nextDefinitions) {
            if (def == null) {
                throw new IllegalArgumentException("[NEKO-4070] Stage definition must not be null");
            }
            copy.put(def.stage(), def);
            if (def.everyTick() != null) {
                hasTick = true;
            }
        }
        this.definitionTable = new DefinitionTable(Collections.unmodifiableMap(copy), hasTick);
    }

    /// Returns an immutable view of currently active {@link StageDefinition}s.
    public Map<String, StageDefinition> definitions() {
        return definitionTable.byName();
    }

    /// Looks up the active {@link StageDefinition} for `stage`, or `null` if undefined.
    public @Nullable StageDefinition definition(@Nullable String stage) {
        if (stage == null || stage.isBlank()) {
            return null;
        }
        return definitionTable.byName().get(stage.trim());
    }

    /// Returns the live mutable server {@link StageHandle}.
    public StageHandle serverHandle() {
        return serverHandleInstance;
    }

    /// Returns the {@link StageHandle} for `ref`:
    /// - {@link StageHandle#EMPTY} when `ref` is null or fake
    /// - {@link StageHandle#clientReadOnly} backed by {@link ClientStageMirror#SHARED} when `ref.clientSide()`
    /// - A live server-side {@link StageHandle} lazily backed by disk storage otherwise
    public StageHandle playerHandle(@Nullable StagePlayerRef ref) {
        if (ref == null || ref.fake()) {
            return StageHandle.EMPTY;
        }
        if (ref.clientSide()) {
            return StageHandle.clientReadOnly(ClientStageMirror.SHARED.playerView());
        }
        PlayerStageBucket bucket = getOrLoadPlayerBucket(ref.uuid(), ref.name());
        return bucket.handle;
    }

    /// Loads the player's stages if needed, updates their cached profile name, and sends a full
    /// player + server stage snapshot via {@link StagePlatformHooks#syncFullToPlayer}.
    public void onPlayerJoin(String playerUuid, @Nullable String playerName) {
        String normalizedUuid = requirePlayerUuid(playerUuid);
        FullSnapshot snapshot = captureFullSnapshot(normalizedUuid, playerName);
        hooks.syncFullToPlayer(
                normalizedUuid,
                snapshot.playerPermanent(),
                snapshot.playerTemporary(),
                snapshot.serverPermanent(),
                snapshot.serverTemporary());
    }

    /// Flushes dirty stage data for `playerUuid` when a player disconnects.
    public void onPlayerLeave(String playerUuid) {
        savePlayer(requirePlayerUuid(playerUuid));
    }

    /// Returns an immutable snapshot of permanent server stages.
    public Set<String> serverPermanentSnapshot() {
        return serverBucket.permanentSnapshot();
    }

    /// Returns an immutable snapshot of temporary server stages and remaining ticks.
    public Map<String, Long> serverTemporarySnapshot() {
        return serverBucket.temporarySnapshot();
    }

    /// Returns an immutable snapshot of permanent stages for `playerUuid` (loading from disk if needed).
    public Set<String> playerPermanentSnapshot(String playerUuid) {
        return getOrLoadPlayerBucket(requirePlayerUuid(playerUuid), null).permanentSnapshot();
    }

    /// Returns an immutable snapshot of temporary stages for `playerUuid` (loading from disk if needed).
    public Map<String, Long> playerTemporarySnapshot(String playerUuid) {
        return getOrLoadPlayerBucket(requirePlayerUuid(playerUuid), null).temporarySnapshot();
    }

    /// Returns an atomic snapshot of both permanent and temporary stages for `playerUuid`.
    public StageSnapshot playerSnapshot(String playerUuid) {
        return getOrLoadPlayerBucket(requirePlayerUuid(playerUuid), null).stageSnapshot();
    }

    /// Flushes server stages to `server.json` if dirty and `worldStageDir` is configured.
    public void saveServer() {
        if (worldStageDir == null) {
            return;
        }
        saveBucket(serverBucket, (perm, temp) -> StagePersistence.writeServer(worldStageDir, perm, temp));
    }

    /// Flushes stages for `playerUuid` to `players/<uuid>.json` if dirty and bound to disk.
    public void savePlayer(String playerUuid) {
        String uuid = requirePlayerUuid(playerUuid);
        if (worldStageDir == null) {
            return;
        }
        PlayerStageBucket bucket = playerBuckets.get(uuid);
        if (bucket == null) {
            return;
        }
        saveBucket(bucket, (perm, temp) -> StagePersistence.writePlayer(worldStageDir, uuid, perm, temp));
    }

    /// Flushes all dirty server and player stage records to disk when `worldStageDir` is non-null.
    public void saveAll() {
        if (worldStageDir == null) {
            return;
        }
        saveServer();
        for (String uuid : playerBuckets.keySet()) {
            savePlayer(uuid);
        }
    }

    /// Advances server and loaded player stage timers by one server tick, running configured
    /// {@link StageDefinition#everyTick()} callbacks, expiring temporary stages that reach `0`,
    /// firing {@link StageEvents#EXPIRED} and {@link StageEvents#REMOVED} (`reason="expired"`),
    /// and dispatching delta sync packets and notifications.
    public void tickServer() {
        DefinitionTable defs = this.definitionTable;
        List<PendingTickCallback> tickCallbacks = new ArrayList<>();
        List<ExpiredEntry> expiredEntries = new ArrayList<>();

        lock.lock();
        try {
            tickBucketLocked(serverBucket, null, "", defs, tickCallbacks, expiredEntries);
            for (PlayerStageBucket bucket : playerBuckets.values()) {
                if (!defs.anyEveryTick() && bucket.temporary.isEmpty()) {
                    continue;
                }
                tickBucketLocked(bucket, bucket.uuid, bucket.lastKnownName, defs, tickCallbacks, expiredEntries);
            }
        } finally {
            lock.unlock();
        }

        StagePlatformHooks currentHooks = this.hooks;
        RuntimeException syncFailure = null;
        for (ExpiredEntry expired : expiredEntries) {
            try {
                if (expired.isServer()) {
                    StageSnapshot snapshot = expired.serverSnapshot();
                    currentHooks.syncServerDelta(
                            "expire", expired.stage(), 0L, snapshot.permanent(), snapshot.temporary());
                } else {
                    currentHooks.syncPlayerDelta(expired.playerUuid(), "expire", expired.stage(), 0L);
                }
            } catch (RuntimeException failure) {
                if (syncFailure == null) {
                    syncFailure = failure;
                } else {
                    syncFailure.addSuppressed(failure);
                }
            }
        }

        for (PendingTickCallback pending : tickCallbacks) {
            StageTickContext context = buildTickContext(
                    pending.playerUuid(), pending.fallbackPlayerName(), pending.stage(), pending.remainingTicks());
            invokeCallbackSafely("everyTick", pending.stage(), pending.callback(), context);
        }

        for (ExpiredEntry expired : expiredEntries) {
            String stage = expired.stage();
            StageDefinition def = defs.byName().get(stage);
            String playerName = expired.isServer()
                    ? ""
                    : resolvePlayerName(expired.playerUuid(), expired.fallbackPlayerName());
            if (def != null && def.whenExpired() != null) {
                StageTickContext context = expired.isServer()
                        ? StageTickContext.forServer(stage, 0L)
                        : StageTickContext.forPlayer(stage, expired.playerUuid(), playerName, 0L);
                invokeCallbackSafely("whenExpired", stage, def.whenExpired(), context);
            }
            StableStageChangeEvent event = expired.isServer()
                    ? StableStageChangeEvent.forServer(stage, true, 0L, "expired")
                    : StableStageChangeEvent.forPlayer(stage, expired.playerUuid(), playerName, true, 0L, "expired");
            StageEvents.EXPIRED.post(event, stage);
            StageEvents.REMOVED.post(event, stage);
            currentHooks.notifyStageChange(
                    expired.isServer() ? "server" : "player",
                    expired.playerUuid(),
                    stage,
                    false,
                    def,
                    StageNotifyOptions.DEFAULT);
        }

        if (syncFailure != null) {
            throw syncFailure;
        }
    }

    private void tickBucketLocked(
            StageBucket bucket,
            @Nullable String playerUuid,
            String fallbackPlayerName,
            DefinitionTable defs,
            List<PendingTickCallback> tickCallbacks,
            List<ExpiredEntry> expiredEntries) {
        Map<String, StageDefinition> activeDefs = defs.byName();
        if (defs.anyEveryTick()) {
            for (String stage : bucket.permanent) {
                StageDefinition def = activeDefs.get(stage);
                if (def != null && def.everyTick() != null) {
                    tickCallbacks.add(new PendingTickCallback(
                            def.everyTick(), stage, playerUuid, fallbackPlayerName, -1L));
                }
            }
        }
        List<String> newlyExpired = bucket.tick((stage, nextTicks) -> {
            StageDefinition def = activeDefs.get(stage);
            if (def != null && def.everyTick() != null) {
                tickCallbacks.add(new PendingTickCallback(
                        def.everyTick(), stage, playerUuid, fallbackPlayerName, nextTicks));
            }
        });
        if (!newlyExpired.isEmpty()) {
            StageSnapshot serverSnapshot = playerUuid == null ? bucket.stageSnapshot() : null;
            for (String stage : newlyExpired) {
                expiredEntries.add(new ExpiredEntry(playerUuid, fallbackPlayerName, stage, serverSnapshot));
            }
        }
    }

    private void saveBucket(StageBucket bucket, BiConsumer<Set<String>, Map<String, Long>> writer) {
        StageSnapshot snapshot;
        lock.lock();
        try {
            if (!bucket.dirty) {
                return;
            }
            snapshot = bucket.stageSnapshot();
            bucket.dirty = false;
        } finally {
            lock.unlock();
        }
        try {
            writer.accept(snapshot.permanent(), snapshot.temporary());
        } catch (RuntimeException e) {
            lock.lock();
            try {
                bucket.dirty = true;
            } finally {
                lock.unlock();
            }
            throw e;
        }
    }

    private FullSnapshot captureFullSnapshot(String normalizedUuid, @Nullable String playerName) {
        PlayerStageBucket bucket = getOrLoadPlayerBucket(normalizedUuid, playerName);
        return captureFullSnapshot(bucket);
    }

    private FullSnapshot captureFullSnapshot(PlayerStageBucket bucket) {
        lock.lock();
        try {
            StageBucket.Snapshot playerSnap = bucket.snapshot();
            StageBucket.Snapshot serverSnap = serverBucket.snapshot();
            return new FullSnapshot(
                    playerSnap.permanent(),
                    playerSnap.temporary(),
                    serverSnap.permanent(),
                    serverSnap.temporary());
        } finally {
            lock.unlock();
        }
    }

    private static String requirePlayerUuid(@Nullable String playerUuid) {
        if (playerUuid == null || playerUuid.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4070] Player UUID must not be blank");
        }
        return playerUuid.trim();
    }

    private PlayerStageBucket getOrLoadPlayerBucket(String rawUuid, @Nullable String hintName) {
        String uuid = rawUuid.trim();
        PlayerStageBucket existing = playerBuckets.get(uuid);
        if (existing != null) {
            updateHintName(existing, hintName);
            return existing;
        }
        Object loadLock = playerLoadLocks.computeIfAbsent(uuid, ignored -> new Object());
        synchronized (loadLock) {
            try {
                existing = playerBuckets.get(uuid);
                if (existing != null) {
                    updateHintName(existing, hintName);
                    return existing;
                }
                PlayerStageBucket created = new PlayerStageBucket(uuid, hintName != null ? hintName : "");
                if (worldStageDir != null) {
                    StagePersistence.StageData data = StagePersistence.readPlayer(worldStageDir, uuid);
                    created.loadFrom(data.permanent(), data.temporary());
                }
                PlayerStageBucket raced;
                lock.lock();
                try {
                    raced = playerBuckets.putIfAbsent(uuid, created);
                } finally {
                    lock.unlock();
                }
                if (raced != null) {
                    updateHintName(raced, hintName);
                    return raced;
                }
                return created;
            } finally {
                playerLoadLocks.remove(uuid, loadLock);
            }
        }
    }

    private static void updateHintName(PlayerStageBucket bucket, @Nullable String hintName) {
        if (hintName != null && !hintName.isBlank()) {
            bucket.lastKnownName = hintName;
        }
    }

    private String resolvePlayerName(String uuid, String fallbackName) {
        String onlineName = hooks.resolveOnlinePlayerName(uuid);
        if (onlineName != null && !onlineName.isBlank()) {
            return onlineName;
        }
        return fallbackName != null ? fallbackName : "";
    }

    private StageTickContext buildTickContext(
            @Nullable String playerUuid,
            String fallbackPlayerName,
            String stage,
            long remainingTicks) {
        if (playerUuid == null) {
            return StageTickContext.forServer(stage, remainingTicks);
        }
        return StageTickContext.forPlayer(
                stage, playerUuid, resolvePlayerName(playerUuid, fallbackPlayerName), remainingTicks);
    }

    private static List<String> validateAllStageNames(@Nullable Collection<String> stages) {
        if (stages == null) {
            throw new IllegalArgumentException("[NEKO-4070] Stage collection must not be null");
        }
        if (stages.isEmpty()) {
            return List.of();
        }
        List<String> validated = new ArrayList<>(stages.size());
        for (String stage : stages) {
            validated.add(validateStageName(stage));
        }
        return validated;
    }

    private static void invokeCallbackSafely(
            String callbackKind,
            String stage,
            Consumer<StageTickContext> callback,
            StageTickContext context) {
        try {
            callback.accept(context);
        } catch (Exception e) {
            NekoJS.LOGGER.error(
                    "[NEKO-4073] Stage '{}' {} callback failed for scope '{}'",
                    stage,
                    callbackKind,
                    context.getScope(),
                    e);
        }
    }

    private final class PlayerStageBucket extends StageBucket {
        final String uuid;
        final StageHandle handle;
        volatile String lastKnownName;

        PlayerStageBucket(String uuid, String lastKnownName) {
            this.uuid = uuid;
            this.lastKnownName = lastKnownName;
            this.handle = new PlayerStageHandle(this);
        }
    }

    private abstract class BaseStageHandle implements StageHandle {

        protected abstract StageBucket bucket();

        protected abstract String scopeName();

        protected abstract @Nullable String playerUuidOrNull();

        protected abstract String playerNameOrEmpty();

        protected @Nullable StageSnapshot captureSyncSnapshotLocked() {
            return null;
        }

        protected abstract void syncSingleDelta(
                String action,
                @Nullable String stage,
                long remainingTicks,
                @Nullable StageSnapshot serverSnapshot);

        @Override
        public boolean has(String stage) {
            if (stage == null || stage.isBlank()) {
                return false;
            }
            return bucket().has(stage.trim());
        }

        @Override
        public List<String> getAll() {
            return bucket().snapshotAll();
        }

        @Override
        public long remainingTicks(String stage) {
            if (stage == null || stage.isBlank()) {
                return 0L;
            }
            return bucket().remainingTicks(stage.trim());
        }

        @Override
        public boolean add(String stage, @Nullable StageNotifyOptions options) {
            rejectCandidateMutation();
            String normalized = validateStageName(stage);
            StageNotifyOptions opts = options != null ? options : StageNotifyOptions.DEFAULT;
            return addValidated(normalized, opts);
        }

        @Override
        public boolean addAll(Collection<String> stages, @Nullable StageNotifyOptions options) {
            rejectCandidateMutation();
            List<String> validated = validateAllStageNames(stages);
            if (validated.isEmpty()) {
                return false;
            }
            StageNotifyOptions opts = options != null ? options : StageNotifyOptions.DEFAULT;
            boolean changed = false;
            for (String stage : validated) {
                changed |= addValidated(stage, opts);
            }
            return changed;
        }

        private boolean addValidated(String normalized, StageNotifyOptions opts) {
            StageDefinition def = definitionTable.byName().get(normalized);
            if (def != null && def.temporary() && def.defaultTicks() > 0L) {
                return grantTemporaryValidated(normalized, def.defaultTicks(), opts);
            }

            StageSnapshot syncSnapshot;
            lock.lock();
            try {
                StageBucket b = bucket();
                if (!b.addPermanent(normalized)) {
                    return false;
                }
                b.dirty = true;
                syncSnapshot = captureSyncSnapshotLocked();
            } finally {
                lock.unlock();
            }

            afterGranted(normalized, false, -1L, "manual", def, opts, syncSnapshot);
            return true;
        }

        @Override
        public boolean grantTemporary(String stage, long ticks, @Nullable StageNotifyOptions options) {
            rejectCandidateMutation();
            String normalized = validateStageName(stage);
            if (ticks <= 0L) {
                throw new IllegalArgumentException(
                        "[NEKO-4070] Temporary stage ticks must be > 0, got: " + ticks);
            }
            StageNotifyOptions opts = options != null ? options : StageNotifyOptions.DEFAULT;
            return grantTemporaryValidated(normalized, ticks, opts);
        }

        private boolean grantTemporaryValidated(String normalized, long ticks, StageNotifyOptions opts) {
            StageSnapshot syncSnapshot;
            lock.lock();
            try {
                StageBucket b = bucket();
                if (!b.addTemporary(normalized, ticks)) {
                    return false;
                }
                b.dirty = true;
                syncSnapshot = captureSyncSnapshotLocked();
            } finally {
                lock.unlock();
            }

            StageDefinition def = definitionTable.byName().get(normalized);
            afterGranted(normalized, true, ticks, "manual", def, opts, syncSnapshot);
            return true;
        }

        @Override
        public boolean remove(String stage, @Nullable StageNotifyOptions options) {
            rejectCandidateMutation();
            String normalized = validateStageName(stage);
            StageNotifyOptions opts = options != null ? options : StageNotifyOptions.DEFAULT;
            return removeValidated(normalized, opts);
        }

        @Override
        public boolean removeAll(Collection<String> stages, @Nullable StageNotifyOptions options) {
            rejectCandidateMutation();
            List<String> validated = validateAllStageNames(stages);
            if (validated.isEmpty()) {
                return false;
            }
            StageNotifyOptions opts = options != null ? options : StageNotifyOptions.DEFAULT;
            boolean changed = false;
            for (String stage : validated) {
                changed |= removeValidated(stage, opts);
            }
            return changed;
        }

        private boolean removeValidated(String normalized, StageNotifyOptions opts) {
            ReplacementChange removed;
            StageSnapshot syncSnapshot;

            lock.lock();
            try {
                StageBucket b = bucket();
                removed = b.remove(normalized);
                if (removed == null) {
                    return false;
                }
                b.dirty = true;
                syncSnapshot = captureSyncSnapshotLocked();
            } finally {
                lock.unlock();
            }

            StageDefinition def = definitionTable.byName().get(normalized);
            syncSingleDelta("remove", normalized, 0L, syncSnapshot);
            StableStageChangeEvent event = createChangeEvent(normalized, removed.temporary(), 0L, "manual");
            StageEvents.REMOVED.post(event, normalized);
            hooks.notifyStageChange(scopeName(), playerUuidOrNull(), normalized, false, def, opts);
            return true;
        }

        @Override
        public boolean clear() {
            rejectCandidateMutation();
            List<ReplacementChange> removed;
            StageSnapshot syncSnapshot;
            lock.lock();
            try {
                StageBucket b = bucket();
                removed = b.drainAll();
                if (removed.isEmpty()) {
                    return false;
                }
                b.dirty = true;
                syncSnapshot = captureSyncSnapshotLocked();
            } finally {
                lock.unlock();
            }

            syncSingleDelta("clear", "", 0L, syncSnapshot);
            for (ReplacementChange item : removed) {
                StableStageChangeEvent event =
                        createChangeEvent(item.stage(), item.temporary(), 0L, "clear");
                StageEvents.REMOVED.post(event, item.stage());
            }
            return true;
        }

        @Override
        public boolean replace(Collection<String> stages) {
            rejectCandidateMutation();
            List<String> validated = validateAllStageNames(stages);
            Set<String> targetPermanent = new LinkedHashSet<>();
            Map<String, Long> targetTemporary = new LinkedHashMap<>();
            Map<String, StageDefinition> activeDefs = definitionTable.byName();
            for (String stage : validated) {
                StageDefinition def = activeDefs.get(stage);
                if (def != null && def.temporary() && def.defaultTicks() > 0L) {
                    if (!targetPermanent.contains(stage)) {
                        targetTemporary.put(stage, def.defaultTicks());
                    }
                } else {
                    targetTemporary.remove(stage);
                    targetPermanent.add(stage);
                }
            }

            List<ReplacementChange> changes;
            lock.lock();
            try {
                StageBucket b = bucket();
                if (b.matches(targetPermanent, targetTemporary)) {
                    return false;
                }
                changes = b.diffReplacement(targetPermanent, targetTemporary);
                b.replaceWith(targetPermanent, targetTemporary);
                b.dirty = true;
            } finally {
                lock.unlock();
            }

            hooks.syncReplacement(
                    playerUuidOrNull(),
                    Collections.unmodifiableSet(targetPermanent),
                    Collections.unmodifiableMap(targetTemporary),
                    Collections.unmodifiableList(changes));
            for (ReplacementChange item : changes) {
                if (item.removed()) {
                    StableStageChangeEvent event =
                            createChangeEvent(item.stage(), item.temporary(), 0L, "replace");
                    StageEvents.REMOVED.post(event, item.stage());
                    continue;
                }
                StageDefinition def = activeDefs.get(item.stage());
                if (def != null && def.whenGranted() != null) {
                    invokeCallbackSafely(
                            "whenGranted",
                            item.stage(),
                            def.whenGranted(),
                            createTickContext(item.stage(), item.remainingTicks()));
                }
                StableStageChangeEvent event = createChangeEvent(
                        item.stage(), item.temporary(), item.remainingTicks(), "replace");
                StageEvents.ADDED.post(event, item.stage());
            }
            return true;
        }

        private void afterGranted(
                String stage,
                boolean temporary,
                long remainingTicks,
                String reason,
                @Nullable StageDefinition def,
                StageNotifyOptions options,
                @Nullable StageSnapshot syncSnapshot) {
            syncSingleDelta("add", stage, remainingTicks, syncSnapshot);
            if (def != null && def.whenGranted() != null) {
                invokeCallbackSafely(
                        "whenGranted",
                        stage,
                        def.whenGranted(),
                        createTickContext(stage, remainingTicks));
            }
            StableStageChangeEvent event = createChangeEvent(stage, temporary, remainingTicks, reason);
            StageEvents.ADDED.post(event, stage);
            hooks.notifyStageChange(scopeName(), playerUuidOrNull(), stage, true, def, options);
        }

        private StableStageChangeEvent createChangeEvent(
                String stage, boolean temporary, long remainingTicks, String reason) {
            String uuid = playerUuidOrNull();
            if (uuid == null) {
                return StableStageChangeEvent.forServer(stage, temporary, remainingTicks, reason);
            }
            return StableStageChangeEvent.forPlayer(
                    stage, uuid, playerNameOrEmpty(), temporary, remainingTicks, reason);
        }

        private StageTickContext createTickContext(String stage, long remainingTicks) {
            String uuid = playerUuidOrNull();
            if (uuid == null) {
                return StageTickContext.forServer(stage, remainingTicks);
            }
            return StageTickContext.forPlayer(stage, uuid, playerNameOrEmpty(), remainingTicks);
        }
    }

    private static void rejectCandidateMutation() {
        Context context;
        try {
            context = Context.getCurrent();
        } catch (IllegalStateException noGuestContext) {
            return;
        }
        if (ScriptManager.isCandidateContext(context)) {
            throw new IllegalStateException(
                    "[NEKO-4070] Cannot modify live stages while preparing a script generation");
        }
    }

    private final class ServerStageHandle extends BaseStageHandle {

        @Override
        protected StageBucket bucket() {
            return serverBucket;
        }

        @Override
        protected String scopeName() {
            return "server";
        }

        @Override
        protected @Nullable String playerUuidOrNull() {
            return null;
        }

        @Override
        protected String playerNameOrEmpty() {
            return "";
        }

        @Override
        protected StageSnapshot captureSyncSnapshotLocked() {
            return serverBucket.stageSnapshot();
        }

        @Override
        protected void syncSingleDelta(
                String action,
                @Nullable String stage,
                long remainingTicks,
                @Nullable StageSnapshot serverSnapshot) {
            hooks.syncServerDelta(
                    action, stage, remainingTicks, serverSnapshot.permanent(), serverSnapshot.temporary());
        }

        @Override
        public boolean sync() {
            rejectCandidateMutation();
            if (!hooks.hasSyncRecipient(null)) {
                return false;
            }
            StageBucket.Snapshot snapshot = serverBucket.snapshot();
            hooks.syncReplacement(null, snapshot.permanent(), snapshot.temporary(), List.of());
            return true;
        }
    }

    private final class PlayerStageHandle extends BaseStageHandle {
        private final PlayerStageBucket playerBucket;

        PlayerStageHandle(PlayerStageBucket playerBucket) {
            this.playerBucket = playerBucket;
        }

        @Override
        protected StageBucket bucket() {
            return playerBucket;
        }

        @Override
        protected String scopeName() {
            return "player";
        }

        @Override
        protected String playerUuidOrNull() {
            return playerBucket.uuid;
        }

        @Override
        protected String playerNameOrEmpty() {
            return resolvePlayerName(playerBucket.uuid, playerBucket.lastKnownName);
        }

        @Override
        protected void syncSingleDelta(
                String action,
                @Nullable String stage,
                long remainingTicks,
                @Nullable StageSnapshot serverSnapshot) {
            hooks.syncPlayerDelta(playerBucket.uuid, action, stage, remainingTicks);
        }

        @Override
        public boolean sync() {
            rejectCandidateMutation();
            if (!hooks.hasSyncRecipient(playerBucket.uuid)) {
                return false;
            }
            FullSnapshot snapshot = captureFullSnapshot(playerBucket);
            hooks.resyncFullToPlayer(
                    playerBucket.uuid,
                    snapshot.playerPermanent(),
                    snapshot.playerTemporary(),
                    snapshot.serverPermanent(),
                    snapshot.serverTemporary());
            return true;
        }
    }

    private record PendingTickCallback(
            Consumer<StageTickContext> callback,
            String stage,
            @Nullable String playerUuid,
            String fallbackPlayerName,
            long remainingTicks) {
    }

    private record ExpiredEntry(
            @Nullable String playerUuid,
            String fallbackPlayerName,
            String stage,
            @Nullable StageSnapshot serverSnapshot) {
        boolean isServer() {
            return playerUuid == null;
        }
    }
}
