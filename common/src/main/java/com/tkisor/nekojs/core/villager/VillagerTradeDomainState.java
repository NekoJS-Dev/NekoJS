package com.tkisor.nekojs.core.villager;

import graal.graalvm.polyglot.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.tkisor.nekojs.script.ScriptManager;

/// Tracks the last committed trade snapshot and retained or retired listings for one platform
/// assembly. Only active script generations can read the snapshot.
public final class VillagerTradeDomainState {

    private final String adapterId;
    private final boolean available;

    private long committedGeneration;
    private VillagerTradeSetSnapshot committedSnapshot = VillagerTradeSetSnapshot.EMPTY;
    private final List<String> unrestoredKeys = new ArrayList<>();
    private final Set<String> retiredKeys = new LinkedHashSet<>();
    private final Map<String, VillagerTradeDeclaration> retainedDeclarations = new LinkedHashMap<>();

    public VillagerTradeDomainState(String adapterId, boolean available) {
        this.adapterId = adapterId;
        this.available = available;
    }

    /** Adapter node id that owns this state ({@code "unavailable"} when the node has none). */
    public String adapterId() {
        return adapterId;
    }

    /** Whether the node behind this state can perform registry mutation at all. */
    public boolean available() {
        return available;
    }

    /** Whether this domain ever committed a batch (used to decide zero-participation reloads). */
    public synchronized boolean hasCommittedRecords() {
        return committedGeneration > 0L;
    }

    /** Generation number of the last commit ({@code 0} when nothing was committed yet). */
    public synchronized long committedGeneration() {
        return committedGeneration;
    }

    public synchronized VillagerTradeSetSnapshot committedSnapshot() {
        return committedSnapshot;
    }

    private String snapshotFailure;

    /** Refreshes the resource epoch without publishing another script generation. */
    public synchronized void refreshSnapshot(VillagerTradeSetSnapshot snapshot) {
        this.committedSnapshot = VillagerTradeSetSnapshot.of(snapshot.registryEpoch(), committedSnapshot.countsByTradeSet());
        this.snapshotFailure = null;
    }

    /// Materializes current declarations plus omitted listings that were not explicitly retired.
    public synchronized List<VillagerTradeDeclaration> effectiveDeclarations(VillagerTradeCandidatePlan plan) {
        return mergeDeclarations(plan.batch());
    }

    synchronized List<VillagerTradeDeclaration> mergeDeclarations(VillagerTradeCandidatePlan.Batch batch) {
        if (retainedDeclarations.isEmpty()) {
            return batch.declarations();
        }
        var effective = new LinkedHashMap<>(retainedDeclarations);
        Set<String> obsoleteSets = batch.obsoleteTradeSets();
        if (!obsoleteSets.isEmpty()) {
            effective.values().removeIf(declaration -> obsoleteSets.contains(declaration.tradeSetId()));
        }
        batch.declarations().forEach(declaration -> effective.put(declaration.key(), declaration));
        return List.copyOf(effective.values());
    }

    /** Prevents a failed registry replay from being reported as an active query result. */
    public synchronized void invalidateSnapshot(String reason) {
        this.snapshotFailure = reason;
    }

    /// Publishes the next snapshot. Omitted listings remain active and are reported as unrestored
    /// unless the batch explicitly retires their trade set. Redeclaration clears both records.
    public synchronized void noteCommitted(VillagerTradeCandidatePlan plan, VillagerTradeSetSnapshot snapshot) {
        var batch = plan.batch();
        noteCommitted(batch, mergeDeclarations(batch), snapshot);
    }

    synchronized void noteCommitted(VillagerTradeCandidatePlan.Batch batch, List<VillagerTradeDeclaration> effective,
                                    VillagerTradeSetSnapshot snapshot) {
        Set<String> declaredKeys = new LinkedHashSet<>();
        Map<String, Integer> declaredCounts = new LinkedHashMap<>();
        VillagerTradeCandidatePlan.groupDeclaredKeys(batch.declarations()).forEach((set, keys) -> {
            declaredKeys.addAll(keys);
            declaredCounts.put(set, keys.size());
        });

        Set<String> stillUnrestored = new LinkedHashSet<>(unrestoredKeys);
        stillUnrestored.addAll(acceptedDeclaredKeys);
        stillUnrestored.removeAll(declaredKeys);
        retiredKeys.removeAll(declaredKeys);
        Set<String> obsoleteSets = batch.obsoleteTradeSets();
        if (!obsoleteSets.isEmpty()) {
            for (String key : retainedDeclarations.keySet()) {
                if (!declaredKeys.contains(key) && obsoleteSets.contains(tradeSetOf(key))) {
                    retiredKeys.add(key);
                    stillUnrestored.remove(key);
                }
            }
        }

        this.committedGeneration++;
        this.committedSnapshot = VillagerTradeSetSnapshot.of(snapshot.registryEpoch(), declaredCounts);
        retainedDeclarations.clear();
        effective.forEach(declaration -> retainedDeclarations.put(declaration.key(), declaration));
        this.snapshotFailure = null;
        this.acceptedDeclaredKeys.clear();
        this.acceptedDeclaredKeys.addAll(declaredKeys);
        this.unrestoredKeys.clear();
        this.unrestoredKeys.addAll(stillUnrestored);
    }

    /// Returns a read-only snapshot for the calling script. Missing or inactive contexts
    /// and unavailable snapshots yield `STALE`, never another generation's data.
    public VillagerTradeQuerySurface query(Context context) {
        long generation = context == null ? -1L
                : ScriptManager.activeGenerationOf(context);
        if (generation < 0L) {
            return VillagerTradeQuerySurface.stale(
                    context == null ? "no-script-context" : "generation-not-active", -1L);
        }
        if (!available) {
            return VillagerTradeQuerySurface.stale("node-unavailable:" + adapterId, generation);
        }
        synchronized (this) {
            if (snapshotFailure != null) {
                return VillagerTradeQuerySurface.stale(snapshotFailure, generation);
            }
            if (committedGeneration == 0L) {
                return VillagerTradeQuerySurface.stale("no-commit-yet", generation);
            }
            return VillagerTradeQuerySurface.active(generation, adapterId, committedSnapshot,
                    unrestoredKeys, List.copyOf(retiredKeys));
        }
    }

    private static String tradeSetOf(String listingKey) {
        int separator = listingKey.indexOf('|');
        return separator < 0 ? listingKey : listingKey.substring(0, separator);
    }

    /** Declared keys accepted by the last commit (input for the unrestored calculation). */
    private final Set<String> acceptedDeclaredKeys = new LinkedHashSet<>();

    /** Root close: drops the domain records so independent test roots start clean. */
    public synchronized void reset() {
        committedGeneration = 0L;
        committedSnapshot = VillagerTradeSetSnapshot.EMPTY;
        snapshotFailure = null;
        acceptedDeclaredKeys.clear();
        unrestoredKeys.clear();
        retiredKeys.clear();
        retainedDeclarations.clear();
    }

    /** Diagnostic copy of the current records (no live collections leave this object). */
    public synchronized Map<String, Object> describeRecords() {
        Map<String, Object> records = new LinkedHashMap<>();
        records.put("generation", committedGeneration);
        records.put("adapter", adapterId);
        records.put("available", available);
        records.put("tradeSets", committedSnapshot.tradeSetIds());
        records.put("unrestored", List.copyOf(unrestoredKeys));
        records.put("retired", List.copyOf(retiredKeys));
        return records;
    }
}
