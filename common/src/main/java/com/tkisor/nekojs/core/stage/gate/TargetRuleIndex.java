package com.tkisor.nekojs.core.stage.gate;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/// Immutable O(1) lookup index for target-keyed stage gate rules with optional tag and namespace
/// selectors. Namespace rules are pre-merged into `byId` at compile time so hot-path lookups
/// perform a single map probe without allocating.
final class TargetRuleIndex<T extends StageGateDeclaration> {

    record IndexedRule<T>(int priority, int order, T rule) {
        static final Comparator<IndexedRule<?>> COMPARATOR = Comparator
                .<IndexedRule<?>>comparingInt(IndexedRule::priority).reversed()
                .thenComparingInt(IndexedRule::order);
    }

    @FunctionalInterface
    interface ObjIntPredicate<T> {
        boolean test(T rule, int value);
    }

    private final Map<NekoId, List<IndexedRule<T>>> byId;
    private final Map<String, List<IndexedRule<T>>> byNamespace;

    private TargetRuleIndex(
            Map<NekoId, List<IndexedRule<T>>> byId,
            Map<String, List<IndexedRule<T>>> byNamespace
    ) {
        this.byId = byId;
        this.byNamespace = byNamespace;
    }

    static <T extends StageGateDeclaration> Builder<T> builder() {
        return new Builder<>();
    }

    /// Returns all rules matching `targetId` sorted by priority descending then order ascending,
    /// or `null` if none match.
    @Nullable List<IndexedRule<T>> rulesFor(NekoId targetId) {
        List<IndexedRule<T>> rules = byId.get(targetId);
        if (rules != null) {
            return rules;
        }
        return byNamespace.isEmpty() ? null : byNamespace.get(targetId.namespace());
    }

    /// Returns all explicitly indexed target IDs (exact + expanded tags + expanded namespaces).
    Set<NekoId> exactIds() {
        return byId.keySet();
    }

    /// Returns all matching gate declarations for `targetId` in priority/order sequence.
    List<T> matchingRules(NekoId targetId) {
        Objects.requireNonNull(targetId, "targetId");
        List<IndexedRule<T>> rules = rulesFor(targetId);
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        List<T> out = new ArrayList<>(rules.size());
        for (IndexedRule<T> entry : rules) {
            out.add(entry.rule());
        }
        return Collections.unmodifiableList(out);
    }

    /// Single-pass zero-allocation check returning the first denying rule at the highest priority
    /// tier, or `null` when allowed.
    @Nullable T firstDenied(
            NekoId targetId,
            StageReadView playerStages,
            StageReadView serverStages,
            @Nullable Predicate<T> allowWhenLocked
    ) {
        Objects.requireNonNull(targetId, "targetId");
        List<IndexedRule<T>> rules = rulesFor(targetId);
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        int topPriority = rules.getFirst().priority();
        for (IndexedRule<T> entry : rules) {
            if (entry.priority() < topPriority) {
                break;
            }
            T gate = entry.rule();
            if ((allowWhenLocked == null || !allowWhenLocked.test(gate))
                    && !CompiledStageGateSnapshot.isUnlocked(gate.stage(), gate.scope(), playerStages, serverStages)) {
                return gate;
            }
        }
        return null;
    }

    /// Single-pass zero-allocation check with an extra applicability predicate and context argument.
    <C> @Nullable T firstDenied(
            NekoId targetId,
            @Nullable C context,
            BiPredicate<T, @Nullable C> applies,
            StageReadView playerStages,
            StageReadView serverStages,
            @Nullable Predicate<T> allowWhenLocked
    ) {
        Objects.requireNonNull(targetId, "targetId");
        List<IndexedRule<T>> rules = rulesFor(targetId);
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        boolean hasTier = false;
        int topPriority = 0;
        for (IndexedRule<T> entry : rules) {
            if (hasTier && entry.priority() < topPriority) {
                break;
            }
            T gate = entry.rule();
            if (!applies.test(gate, context)) {
                continue;
            }
            if (!hasTier) {
                hasTier = true;
                topPriority = entry.priority();
            }
            if ((allowWhenLocked == null || !allowWhenLocked.test(gate))
                    && !CompiledStageGateSnapshot.isUnlocked(gate.stage(), gate.scope(), playerStages, serverStages)) {
                return gate;
            }
        }
        return null;
    }

    /// Single-pass zero-allocation check with a primitive `int` context argument (avoids boxing).
    @Nullable T firstDeniedInt(
            NekoId targetId,
            int context,
            ObjIntPredicate<T> applies,
            StageReadView playerStages,
            StageReadView serverStages,
            @Nullable Predicate<T> allowWhenLocked
    ) {
        Objects.requireNonNull(targetId, "targetId");
        List<IndexedRule<T>> rules = rulesFor(targetId);
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        boolean hasTier = false;
        int topPriority = 0;
        for (IndexedRule<T> entry : rules) {
            if (hasTier && entry.priority() < topPriority) {
                break;
            }
            T gate = entry.rule();
            if (!applies.test(gate, context)) {
                continue;
            }
            if (!hasTier) {
                hasTier = true;
                topPriority = entry.priority();
            }
            if ((allowWhenLocked == null || !allowWhenLocked.test(gate))
                    && !CompiledStageGateSnapshot.isUnlocked(gate.stage(), gate.scope(), playerStages, serverStages)) {
                return gate;
            }
        }
        return null;
    }

    /// Returns `true` if no highest-priority rule denies the action for `targetId`.
    boolean isAllowed(
            NekoId targetId,
            StageReadView playerStages,
            StageReadView serverStages,
            @Nullable Predicate<T> allowWhenLocked
    ) {
        return firstDenied(targetId, playerStages, serverStages, allowWhenLocked) == null;
    }

    /// Returns `true` if no highest-priority applicable rule denies the action for `targetId`.
    <C> boolean isAllowed(
            NekoId targetId,
            @Nullable C context,
            BiPredicate<T, @Nullable C> applies,
            StageReadView playerStages,
            StageReadView serverStages,
            @Nullable Predicate<T> allowWhenLocked
    ) {
        return firstDenied(targetId, context, applies, playerStages, serverStages, allowWhenLocked) == null;
    }

    static <K, V> void addToList(Map<K, List<V>> map, K key, V value) {
        map.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
    }

    /// Sorts each list in `raw` with `comparator`, applies an optional post-sort transform,
    /// and returns an unmodifiable map of immutable lists.
    static <K, V> Map<K, List<V>> freezeMap(
            Map<K, List<V>> raw,
            Comparator<? super V> comparator,
            @Nullable UnaryOperator<List<V>> postSort
    ) {
        if (raw.isEmpty()) {
            return Map.of();
        }
        Map<K, List<V>> out = new HashMap<>(raw.size());
        for (Map.Entry<K, List<V>> entry : raw.entrySet()) {
            List<V> list = entry.getValue();
            list.sort(comparator);
            if (postSort != null) {
                list = postSort.apply(list);
            }
            out.put(entry.getKey(), List.copyOf(list));
        }
        return Collections.unmodifiableMap(out);
    }

    static <T> List<IndexedRule<T>> deduplicateByOrder(List<IndexedRule<T>> sorted) {
        if (sorted.size() <= 1) {
            return sorted;
        }
        List<IndexedRule<T>> dedup = new ArrayList<>(sorted.size());
        int prevOrder = -1;
        for (IndexedRule<T> item : sorted) {
            if (item.order() != prevOrder) {
                dedup.add(item);
                prevOrder = item.order();
            }
        }
        return dedup;
    }

    static final class Builder<T extends StageGateDeclaration> {
        private final Map<NekoId, List<IndexedRule<T>>> byId = new HashMap<>();
        private final Map<String, List<IndexedRule<T>>> byNamespace = new HashMap<>();

        /// Indexes a rule against exact target IDs only.
        void addExact(T gate, int order, Collection<NekoId> exactIds) {
            IndexedRule<T> entry = new IndexedRule<>(gate.priority(), order, gate);
            for (NekoId id : exactIds) {
                addToList(byId, id, entry);
            }
        }

        /// Indexes a rule against exact IDs, expanded tags, and namespaces, returning the full
        /// expanded ID set.
        Set<NekoId> addWithSelectors(
                T gate,
                int order,
                Collection<NekoId> exactIds,
                Collection<NekoId> tagIds,
                Collection<String> namespaces,
                Function<NekoId, Set<NekoId>> tagExpander,
                Function<String, Set<NekoId>> namespaceExpander
        ) {
            IndexedRule<T> entry = new IndexedRule<>(gate.priority(), order, gate);
            Set<NekoId> expanded = new LinkedHashSet<>(exactIds);
            for (NekoId tagId : tagIds) {
                expanded.addAll(tagExpander.apply(tagId));
            }
            for (String ns : namespaces) {
                addToList(byNamespace, ns, entry);
                expanded.addAll(namespaceExpander.apply(ns));
            }
            for (NekoId id : expanded) {
                addToList(byId, id, entry);
            }
            return expanded;
        }

        TargetRuleIndex<T> build() {
            if (!byNamespace.isEmpty()) {
                byId.forEach((id, rules) -> {
                    List<IndexedRule<T>> namespaceRules = byNamespace.get(id.namespace());
                    if (namespaceRules != null) {
                        rules.addAll(namespaceRules);
                    }
                });
            }
            return new TargetRuleIndex<>(
                    freezeMap(byId, IndexedRule.COMPARATOR, TargetRuleIndex::deduplicateByOrder),
                    freezeMap(byNamespace, IndexedRule.COMPARATOR, TargetRuleIndex::deduplicateByOrder)
            );
        }
    }
}
