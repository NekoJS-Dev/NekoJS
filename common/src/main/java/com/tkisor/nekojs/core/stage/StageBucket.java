package com.tkisor.nekojs.core.stage;

import com.tkisor.nekojs.core.stage.StagePlatformHooks.ReplacementChange;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/// Package-private mutable container for permanent and temporary stages shared by
/// {@link StageStore} and {@link ClientStageMirror}.
///
/// Callers must hold their owning lock before reading or mutating any bucket state.
class StageBucket {

    final Set<String> permanent = new LinkedHashSet<>();
    final Map<String, Long> temporary = new LinkedHashMap<>();
    boolean dirty = false;

    /// Immutable normalized pair of disjoint permanent and temporary stage collections.
    record NormalizedStages(Set<String> permanent, Map<String, Long> temporary) {
    }

    boolean isEmpty() {
        return permanent.isEmpty() && temporary.isEmpty();
    }

    boolean has(String normalizedStage) {
        return permanent.contains(normalizedStage) || temporary.containsKey(normalizedStage);
    }

    List<String> snapshotAll() {
        if (isEmpty()) {
            return List.of();
        }
        Set<String> union = new LinkedHashSet<>(permanent.size() + temporary.size());
        union.addAll(permanent);
        union.addAll(temporary.keySet());
        return List.copyOf(union);
    }

    long remainingTicks(String normalizedStage) {
        if (permanent.contains(normalizedStage)) {
            return -1L;
        }
        Long ticks = temporary.get(normalizedStage);
        return ticks != null && ticks > 0L ? ticks : 0L;
    }

    Set<String> permanentSnapshot() {
        return permanent.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(permanent));
    }

    Map<String, Long> temporarySnapshot() {
        return temporary.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(temporary));
    }

    StageStore.StageSnapshot snapshot() {
        return new StageStore.StageSnapshot(permanentSnapshot(), temporarySnapshot());
    }

    boolean matches(Set<String> nextPermanent, Map<String, Long> nextTemporary) {
        return permanent.equals(nextPermanent) && temporary.equals(nextTemporary);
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
        replaceValidated(normalized.permanent(), normalized.temporary());
    }

    /// Replaces both collections with already-validated, disjoint stage collections.
    void replaceValidated(Set<String> nextPermanent, Map<String, Long> nextTemporary) {
        permanent.clear();
        permanent.addAll(nextPermanent);
        temporary.clear();
        temporary.putAll(nextTemporary);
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
            if (!permanent.contains(oldTemp)
                    && !nextPermanent.contains(oldTemp)
                    && !nextTemporary.containsKey(oldTemp)) {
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
            if (!nextPermanent.contains(newTemp)
                    && !permanent.contains(newTemp)
                    && !Objects.equals(temporary.get(newTemp), ticks)) {
                changes.add(new ReplacementChange(newTemp, true, ticks));
            }
        }
        return changes;
    }

    /// Decrements client-side temporary stage timers down to a floor of `1L`.
    void decrementToFloorOne() {
        if (temporary.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Long> entry : temporary.entrySet()) {
            long current = entry.getValue();
            if (current > 1L) {
                entry.setValue(current - 1L);
            }
        }
    }

    void clear() {
        permanent.clear();
        temporary.clear();
    }
}
