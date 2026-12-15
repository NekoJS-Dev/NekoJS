package com.tkisor.nekojs.core.villager;

import com.tkisor.nekojs.core.state.CandidateStatePlan;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.Objects;
import java.util.TreeSet;

/// Collects declarations and obsolete trade sets without changing live trades before commit.
/// Only the first declaration for each {@link VillagerTradeDeclaration#key()} is kept per batch.
public final class VillagerTradeCandidatePlan implements CandidateStatePlan {

    /** Domain id used by reload failure reports and diagnostics. */
    public static final String DOMAIN = "villager-trades";

    private final VillagerTradeApplier applier;
    private final VillagerTradeDomainState state;
    private final Map<String, VillagerTradeDeclaration> declarations = new LinkedHashMap<>();
    private final Set<String> obsoleteTradeSets = new LinkedHashSet<>();
    private volatile String collectionFailure;
    private volatile Throwable collectionError;
    private volatile boolean published;

    public VillagerTradeCandidatePlan(VillagerTradeApplier applier, VillagerTradeDomainState state) {
        this.applier = Objects.requireNonNull(applier, "applier");
        this.state = Objects.requireNonNull(state, "state");
    }

    @Override
    public String domain() {
        return DOMAIN;
    }

    // ---- collection ----

    public synchronized void add(VillagerTradeDeclaration declaration) {
        if (collectionFailure != null) {
            return; // an already failed batch keeps only its first error
        }
        declarations.putIfAbsent(declaration.key(), declaration);
    }

    /** Marks a trade set as no longer managed by scripts (runs in the commit, never mid-collection). */
    public synchronized void markObsoleteTradeSet(String tradeSetId) {
        if (tradeSetId == null || tradeSetId.isBlank()) {
            throw new IllegalArgumentException("obsolete trade set id must not be empty");
        }
        obsoleteTradeSets.add(tradeSetId.trim());
    }

    /// Records the first collection error for rejection at preflight.
    public synchronized void fail(String reason, Throwable error) {
        if (collectionFailure == null) {
            collectionFailure = reason;
            collectionError = error;
        }
    }

    public synchronized List<VillagerTradeDeclaration> declarations() {
        return List.copyOf(declarations.values());
    }

    public synchronized Set<String> obsoleteTradeSets() {
        return Set.copyOf(obsoleteTradeSets);
    }

    public synchronized String collectionFailure() {
        return collectionFailure;
    }

    public synchronized boolean isEmpty() {
        return declarations.isEmpty() && obsoleteTradeSets.isEmpty() && collectionFailure == null;
    }

    /// Capture the two inputs together, independently for preflight and publication.
    synchronized Batch batch() {
        return new Batch(declarations(), obsoleteTradeSets());
    }

    record Batch(List<VillagerTradeDeclaration> declarations, Set<String> obsoleteTradeSets) {}

    /// Declared keys per trade set (unrestored/stale bookkeeping input).
    public synchronized Map<String, List<String>> declaredKeysByTradeSet() {
        return groupDeclaredKeys(declarations.values());
    }

    static Map<String, List<String>> groupDeclaredKeys(Iterable<VillagerTradeDeclaration> declarations) {
        Map<String, List<String>> bySet = new LinkedHashMap<>();
        for (VillagerTradeDeclaration declaration : declarations) {
            bySet.computeIfAbsent(declaration.tradeSetId(), key -> new ArrayList<>())
                    .add(declaration.key());
        }
        return bySet;
    }

    /** Deterministic fingerprint of the batch (parity assertions and equivalent-skip diagnostics). */
    public synchronized String fingerprint() {
        StringBuilder builder = new StringBuilder("villager-trade-plan[v1]:").append(applier.adapterId()).append(';');
        declarations.values().forEach(declaration -> builder.append(declaration.key()).append(';'));
        new TreeSet<>(obsoleteTradeSets).forEach(set -> builder.append("obsolete:").append(set).append(';'));
        if (collectionFailure != null) {
            builder.append("failed(").append(collectionFailure).append(')');
        }
        return builder.toString();
    }

    // ---- CandidateStatePlan: joint preflight / joint publish ----

    @Override
    public void preflight() {
        String failure = collectionFailure;
        if (failure != null) {
            throw new IllegalStateException("villager trade collection failed: " + failure, collectionError);
        }
        applier.preflight(state.effectiveDeclarations(this));
    }

    @Override
    public void publish() {
        if (published) {
            throw new IllegalStateException("villager trade plan already published");
        }
        var batch = batch();
        var effective = state.mergeDeclarations(batch);
        applier.apply(effective, batch.obsoleteTradeSets());
        published = true;
        state.noteCommitted(batch, effective, applier.committedSnapshot());
    }

    /** Whether this batch reached the commit point (diagnostics/tests). */
    public boolean isPublished() {
        return published;
    }
}
