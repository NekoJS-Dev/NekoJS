package com.tkisor.nekojs.core.villager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Collections;

/// Immutable declaration counts by trade set and the registry epoch observed at commit.
public record VillagerTradeSetSnapshot(long registryEpoch, Map<String, Integer> countsByTradeSet) {

    /// Snapshot before the first commit.
    public static final VillagerTradeSetSnapshot EMPTY = new VillagerTradeSetSnapshot(-1L, Map.of());

    public VillagerTradeSetSnapshot {
        countsByTradeSet = Collections.unmodifiableMap(new LinkedHashMap<>(countsByTradeSet));
    }

    public static VillagerTradeSetSnapshot of(long registryEpoch, Map<String, Integer> counts) {
        Map<String, Integer> sorted = new TreeMap<>(counts);
        return new VillagerTradeSetSnapshot(registryEpoch, sorted);
    }

    public boolean isEmpty() {
        return countsByTradeSet.isEmpty();
    }

    /// Returns trade set IDs in snapshot order. [#of] sorts them by ID.
    public List<String> tradeSetIds() {
        return List.copyOf(countsByTradeSet.keySet());
    }

    public int countOf(String tradeSetId) {
        return countsByTradeSet.getOrDefault(tradeSetId, 0);
    }

    public int total() {
        int total = 0;
        for (int count : countsByTradeSet.values()) {
            total += count;
        }
        return total;
    }
}
