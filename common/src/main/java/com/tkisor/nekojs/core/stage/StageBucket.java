package com.tkisor.nekojs.core.stage;

import com.tkisor.nekojs.core.stage.StagePlatformHooks.ReplacementChange;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/// Package-private mutable container for permanent and temporary stages shared by
/// {@link StageStore} and {@link ClientStageMirror}.
///
/// Writers must hold their owning lock before mutating bucket state; every mutation publishes
/// an immutable {@link Snapshot} to a `volatile` field so hot-path reads are completely lock-free.
class StageBucket {

    final Set<String> permanent = new LinkedHashSet<>();
    final Map<String, Long> temporary = new LinkedHashMap<>();
    boolean dirty = false;
    private volatile Snapshot snapshot = Snapshot.EMPTY;

    /// Immutable point-in-time snapshot of disjoint permanent and temporary stages for lock-free reads.
    record Snapshot(Set<String> permanent, Map<String, Long> temporary) {
        static final Snapshot EMPTY = new Snapshot(Set.of(), Map.of());

        boolean isEmpty() {
            return permanent.isEmpty() && temporary.isEmpty();
        }

        StageStore.StageSnapshot toStageSnapshot() {
            return new StageStore.StageSnapshot(permanent, temporary);
        }
    }

    /// Immutable normalized pair of disjoint permanent and temporary stage collections.
    record NormalizedStages(Set<String> permanent, Map<String, Long> temporary) {
    }

    Snapshot snapshot() {
        return this.snapshot;
    }

    void publishSnapshot() {
        if (permanent.isEmpty() && temporary.isEmpty()) {
            this.snapshot = Snapshot.EMPTY;
            return;
        }
        Set<String> permCopy = permanent.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(permanent));
        Map<String, Long> tempCopy = temporary.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(temporary));
        this.snapshot = new Snapshot(permCopy, tempCopy);
    }

    boolean isEmpty() {
        return this.snapshot.isEmpty();
    }

    boolean has(String normalizedStage) {
        Snapshot current = this.snapshot;
        return current.permanent().contains(normalizedStage)
                || current.temporary().containsKey(normalizedStage);
    }

    Set<String> allStages() {
        Snapshot current = this.snapshot;
        if (current.isEmpty()) {
            return Set.of();
        }
        if (current.temporary().isEmpty()) {
            return current.permanent();
        }
        if (current.permanent().isEmpty()) {
            return current.temporary().keySet();
        }
        Set<String> union = new LinkedHashSet<>(current.permanent().size() + current.temporary().size());
        union.addAll(current.permanent());
        union.addAll(current.temporary().keySet());
        return Collections.unmodifiableSet(union);
    }

    List<String> snapshotAll() {
        Set<String> all = allStages();
        return all.isEmpty() ? List.of() : List.copyOf(all);
    }

    long remainingTicks(String normalizedStage) {
        Snapshot current = this.snapshot;
        if (current.permanent().contains(normalizedStage)) {
            return -1L;
        }
        Long ticks = current.temporary().get(normalizedStage);
        return ticks != null && ticks > 0L ? ticks : 0L;
    }

    Set<String> permanentSnapshot() {
        return this.snapshot.permanent();
    }

    Map<String, Long> temporarySnapshot() {
        return this.snapshot.temporary();
    }

    StageStore.StageSnapshot stageSnapshot() {
        return this.snapshot.toStageSnapshot();
    }

    boolean matches(Set<String> nextPermanent, Map<String, Long> nextTemporary) {
        return permanent.equals(nextPermanent) && temporary.equals(nextTemporary);
    }

    /// Populates the bucket from persisted stage collections and publishes the initial snapshot.
    void loadFrom(Set<String> sourcePermanent, Map<String, Long> sourceTemporary) {
        permanent.clear();
        permanent.addAll(sourcePermanent);
        temporary.clear();
        temporary.putAll(sourceTemporary);
        dirty = false;
        publishSnapshot();
    }

    /// Grants a permanent stage, promoting any existing temporary entry, and publishes a new snapshot.
    boolean addPermanent(String normalizedStage) {
        if (permanent.contains(normalizedStage)) {
            return false;
        }
        temporary.remove(normalizedStage);
        permanent.add(normalizedStage);
        publishSnapshot();
        return true;
    }

    /// Grants or updates a temporary stage when not shadowed by a permanent stage, publishing a new snapshot.
    boolean addTemporary(String normalizedStage, long ticks) {
        if (permanent.contains(normalizedStage)) {
            return false;
        }
        Long previous = temporary.put(normalizedStage, ticks);
        if (previous != null && previous == ticks) {
            return false;
        }
        publishSnapshot();
        return true;
    }

    /// Updates a temporary stage timer when not shadowed by a permanent stage, publishing a new snapshot.
    boolean setTemporaryTicks(String normalizedStage, long ticks) {
        return addTemporary(normalizedStage, ticks);
    }

    /// Removes a permanent or temporary stage if present, publishes a new snapshot, and returns
    /// the corresponding removal change (or `null` when absent).
    @Nullable ReplacementChange remove(String normalizedStage) {
        boolean removedPerm = permanent.remove(normalizedStage);
        Long removedTemp = temporary.remove(normalizedStage);
        if (!removedPerm && removedTemp == null) {
            return null;
        }
        publishSnapshot();
        return new ReplacementChange(normalizedStage, !removedPerm, 0L);
    }

    /// Clears all permanent and temporary stages, publishes {@link Snapshot#EMPTY}, and returns
    /// every removed entry in deterministic order.
    List<ReplacementChange> drainAll() {
        if (permanent.isEmpty() && temporary.isEmpty()) {
            return List.of();
        }
        List<ReplacementChange> removed = new ArrayList<>(permanent.size() + temporary.size());
        for (String stage : permanent) {
            removed.add(new ReplacementChange(stage, false, 0L));
        }
        for (String stage : temporary.keySet()) {
            removed.add(new ReplacementChange(stage, true, 0L));
        }
        permanent.clear();
        temporary.clear();
        this.snapshot = Snapshot.EMPTY;
        return removed;
    }

    /// Validates and normalizes stage collections, rejecting blank names and non-positive ticks,
    /// and dropping temporary entries shadowed by permanent stages.
    static NormalizedStages normalize(
            @Nullable Set<String> sourcePermanent,
            @Nullable Map<String, Long> sourceTemporary) {
        Set<String> validatedPerm = new LinkedHashSet<>();
        if (sourcePermanent != null) {
            for (String stage : sourcePermanent) {
                validatedPerm.add(StageStore.validateStageName(stage));
            }
        }
        Map<String, Long> validatedTemp = new LinkedHashMap<>();
        if (sourceTemporary != null) {
            for (Map.Entry<String, Long> entry : sourceTemporary.entrySet()) {
                String stage = StageStore.validateStageName(entry.getKey());
                Long ticks = entry.getValue();
                if (ticks == null || ticks <= 0L) {
                    throw new IllegalArgumentException(
                            "[NEKO-4070] Temporary stage ticks must be > 0 for '" + stage + "', got: " + ticks);
                }
                if (!validatedPerm.contains(stage)) {
                    validatedTemp.put(stage, ticks);
                }
            }
        }
        return new NormalizedStages(
                validatedPerm.isEmpty() ? Set.of() : Collections.unmodifiableSet(validatedPerm),
                validatedTemp.isEmpty() ? Map.of() : Collections.unmodifiableMap(validatedTemp));
    }

    /// Validates inputs and atomically replaces both permanent and temporary stage sets.
    void replace(@Nullable Set<String> nextPermanent, @Nullable Map<String, Long> nextTemporary) {
        NormalizedStages normalized = normalize(nextPermanent, nextTemporary);
        replaceWith(normalized.permanent(), normalized.temporary());
    }

    /// Replaces both collections with already-validated, disjoint stage collections and publishes a new snapshot.
    void replaceWith(Set<String> nextPermanent, Map<String, Long> nextTemporary) {
        permanent.clear();
        permanent.addAll(nextPermanent);
        temporary.clear();
        temporary.putAll(nextTemporary);
        publishSnapshot();
    }

    /// Replaces both collections with already-validated, disjoint stage collections.
    void replaceValidated(Set<String> nextPermanent, Map<String, Long> nextTemporary) {
        replaceWith(nextPermanent, nextTemporary);
    }

    /// Computes ordered removal and addition/update entries transitioning from the current bucket
    /// state to `(nextPermanent, nextTemporary)`.
    List<ReplacementChange> diffReplacement(Set<String> nextPermanent, Map<String, Long> nextTemporary) {
        List<ReplacementChange> changes = new ArrayList<>();
        for (String oldPerm : permanent) {
            if (!nextPermanent.contains(oldPerm) && !nextTemporary.containsKey(oldPerm)) {
                changes.add(new ReplacementChange(oldPerm, false, 0L));
            }
        }
        for (String oldTemp : temporary.keySet()) {
            if (!nextPermanent.contains(oldTemp) && !nextTemporary.containsKey(oldTemp)) {
                changes.add(new ReplacementChange(oldTemp, true, 0L));
            }
        }
        for (String newPerm : nextPermanent) {
            if (!permanent.contains(newPerm)) {
                changes.add(new ReplacementChange(newPerm, false, -1L));
            }
        }
        for (Map.Entry<String, Long> entry : nextTemporary.entrySet()) {
            String newTemp = entry.getKey();
            long ticks = entry.getValue();
            if (!permanent.contains(newTemp) && !Objects.equals(temporary.get(newTemp), ticks)) {
                changes.add(new ReplacementChange(newTemp, true, ticks));
            }
        }
        return changes;
    }

    /// Decrements all temporary stage timers by one server tick, removes expired entries, marks
    /// the bucket dirty, publishes the updated snapshot, and returns expired stage names.
    List<String> tick(BiConsumer<String, Long> onSurvivingTemporary) {
        if (temporary.isEmpty()) {
            return List.of();
        }
        Iterator<Map.Entry<String, Long>> it = temporary.entrySet().iterator();
        List<String> newlyExpired = null;
        while (it.hasNext()) {
            Map.Entry<String, Long> entry = it.next();
            String stage = entry.getKey();
            long nextTicks = entry.getValue() - 1L;
            dirty = true;
            if (nextTicks > 0L) {
                entry.setValue(nextTicks);
                onSurvivingTemporary.accept(stage, nextTicks);
            } else {
                it.remove();
                if (newlyExpired == null) {
                    newlyExpired = new ArrayList<>();
                }
                newlyExpired.add(stage);
            }
        }
        publishSnapshot();
        return newlyExpired != null ? newlyExpired : List.of();
    }

    /// Decrements client-side temporary stage timers down to a floor of `1L` and publishes a new
    /// snapshot when any timer changes.
    void decrementToFloorOne() {
        if (temporary.isEmpty()) {
            return;
        }
        boolean changed = false;
        for (Map.Entry<String, Long> entry : temporary.entrySet()) {
            long current = entry.getValue();
            if (current > 1L) {
                entry.setValue(current - 1L);
                changed = true;
            }
        }
        if (changed) {
            publishSnapshot();
        }
    }

    void clear() {
        if (permanent.isEmpty() && temporary.isEmpty()) {
            this.snapshot = Snapshot.EMPTY;
            return;
        }
        permanent.clear();
        temporary.clear();
        this.snapshot = Snapshot.EMPTY;
    }
}
