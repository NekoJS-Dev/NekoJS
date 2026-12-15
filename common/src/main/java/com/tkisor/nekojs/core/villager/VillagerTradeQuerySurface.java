package com.tkisor.nekojs.core.villager;

import com.tkisor.nekojs.api.annotation.ScriptTypeView;
import com.tkisor.nekojs.api.villager.VillagerTradeQuery;

import java.util.List;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/// Read-only snapshot of committed trades and retained or retired listings.
/// Queries from inactive generations or without a usable snapshot return
/// [Status#STALE] with empty lists and zero counts.
@ScriptTypeView(VillagerTradeQuery.class)
public final class VillagerTradeQuerySurface implements VillagerTradeQuery {

    public enum Status {
        /// The active server generation can read the committed snapshot.
        ACTIVE,
        /// The generation is inactive or no committed snapshot is available.
        STALE
    }

    private final Status status;
    private final String reason;
    private final long generation;
    private final String adapterId;
    private final int total;
    private final List<String> tradeSetIds;
    private final Map<String, Integer> counts;
    private final List<String> unrestoredKeys;
    private final List<String> retiredKeys;

    private VillagerTradeQuerySurface(Status status, String reason, long generation, String adapterId,
            int total, List<String> tradeSetIds, Map<String, Integer> counts,
            List<String> unrestoredKeys, List<String> retiredKeys) {
        this.status = status;
        this.reason = reason;
        this.generation = generation;
        this.adapterId = adapterId;
        this.total = total;
        this.tradeSetIds = List.copyOf(tradeSetIds);
        this.counts = Collections.unmodifiableMap(new LinkedHashMap<>(counts));
        this.unrestoredKeys = List.copyOf(unrestoredKeys);
        this.retiredKeys = List.copyOf(retiredKeys);
    }

    static VillagerTradeQuerySurface stale(String reason, long generation) {
        return new VillagerTradeQuerySurface(Status.STALE, reason, generation, null, 0,
                List.of(), Map.of(), List.of(), List.of());
    }

    static VillagerTradeQuerySurface active(long generation, String adapterId, VillagerTradeSetSnapshot snapshot,
            List<String> unrestoredKeys, List<String> retiredKeys) {
        return new VillagerTradeQuerySurface(Status.ACTIVE, "active-generation", generation, adapterId,
                snapshot.total(), snapshot.tradeSetIds(), snapshot.countsByTradeSet(), unrestoredKeys, retiredKeys);
    }

    /** Explicit "no villager trade adapter on this node" result (never a silent empty snapshot). */
    public static VillagerTradeQuerySurface unavailable(String reason) {
        return new VillagerTradeQuerySurface(Status.STALE, "unavailable:" + reason, -1L, null, 0,
                List.of(), Map.of(), List.of(), List.of());
    }

    /// Whether this query could read a committed snapshot for its generation.
    public Status getStatus() {
        return status;
    }

    /** Why the token is stale ({@code active-generation} when it is not). */
    public String getStatusReason() {
        return reason;
    }

    /// The querying generation, or `-1` if unknown. A stale query may still have a generation.
    public long getGeneration() {
        return generation;
    }

    /** Adapter that committed the snapshot ({@code null} for stale tokens). */
    public String getAdapterId() {
        return adapterId;
    }

    /** Total declarations in the current committed script generation, excluding retained omissions (0 for stale tokens). */
    public int getTotal() {
        return total;
    }

    /** Trade sets declared by the current committed script generation (empty for stale tokens). */
    public List<String> getTradeSetIds() {
        return tradeSetIds;
    }

    /** Current committed generation's declarations for {@code tradeSetId}, excluding retained omissions (0 for stale tokens). */
    public int countOf(String tradeSetId) {
        return counts.getOrDefault(tradeSetId, 0);
    }

    /**
     * Listings that are still active in the registry but that the latest generation no longer
     * declares. They are recorded here instead of being physically deleted by an ordinary reload.
     */
    public List<String> getUnrestoredListingKeys() {
        return unrestoredKeys;
    }

    /** Listings retired because their script declared the trade set obsolete. */
    public List<String> getRetiredListingKeys() {
        return retiredKeys;
    }

    /** Deterministic developer-facing summary (diagnostics, commands, tests). */
    public String describe() {
        if (status == Status.STALE) {
            return "villager-trades query: STALE (" + reason + "); no snapshot is exposed to this generation";
        }
        StringBuilder builder = new StringBuilder("villager-trades query: ACTIVE generation=").append(generation)
                .append(" adapter=").append(adapterId).append(" trades=").append(total);
        for (String tradeSetId : tradeSetIds) {
            builder.append(' ').append(tradeSetId).append('=').append(counts.getOrDefault(tradeSetId, 0));
        }
        if (!unrestoredKeys.isEmpty()) {
            builder.append(" unrestored=").append(unrestoredKeys);
        }
        if (!retiredKeys.isEmpty()) {
            builder.append(" retired=").append(retiredKeys);
        }
        return builder.toString();
    }
}
