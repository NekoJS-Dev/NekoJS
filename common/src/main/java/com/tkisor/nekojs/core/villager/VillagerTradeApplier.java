package com.tkisor.nekojs.core.villager;

import java.util.List;
import java.util.Set;

/// Platform adapter for committing villager trades through [com.tkisor.nekojs.core.state.CandidateStatePlan].
///
/// - [#preflight(List)] resolves and validates the entire batch without changing live trades.
///   An unknown trade set or unavailable registry rejects the batch and leaves active trades intact.
/// - [#apply(List, Set)] restores the adapter's baselines, removes obsolete listings, and applies
///   the full declaration list in order. It must not throw after a successful preflight.
///
/// Recovery covers only entries this adapter injected and trade sets it replaced.
public interface VillagerTradeApplier {

    /** Adapter node id (diagnostics/capability records, e.g. {@code "26.x-trade-set"}). */
    String adapterId();

    /**
     * Whether this node can perform villager trade registry mutation at all. {@code false} is
     * the explicit unavailable answer (e.g. Fabric today): callers must report it, never treat
     * it as a successful no-op.
     */
    boolean available();

    /**
     * Candidate preflight: trade set resolution + whole-batch applicability. Throws
     * {@link VillagerTradeUnavailableException} when the node cannot commit right now (for
     * example the reloadable registries are not ready yet); any other throwable is a rejection
     * of the batch content.
     */
    void preflight(List<VillagerTradeDeclaration> declarations);

    /**
     * Commit the materialized listing set, including omitted listings retained by the domain state.
     * Explicit obsolete sets release their older listings; current declarations can claim them again.
     */
    void apply(List<VillagerTradeDeclaration> declarations, Set<String> obsoleteTradeSets);

    /** Snapshot published by the most recent successful {@link #apply}. */
    VillagerTradeSetSnapshot committedSnapshot();
}
