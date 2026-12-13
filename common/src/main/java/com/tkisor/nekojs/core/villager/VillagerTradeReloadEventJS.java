package com.tkisor.nekojs.core.villager;

import com.tkisor.nekojs.api.annotation.ScriptTypeView;
import com.tkisor.nekojs.api.villager.VillagerTradeReloadEvent;

import java.util.List;
import java.util.Set;

/// Omitting a trade set during reload does not retire it.
/// Explicit retirement restores the baseline at commit.
@ScriptTypeView(VillagerTradeReloadEvent.class)
public final class VillagerTradeReloadEventJS implements VillagerTradeReloadEvent {

    private final VillagerTradeCandidatePlan plan;
    private final VillagerTradeSetSnapshot incoming;

    public VillagerTradeReloadEventJS(VillagerTradeCandidatePlan plan, VillagerTradeSetSnapshot incoming) {
        this.plan = plan;
        this.incoming = incoming;
    }

    /** Trade sets that will carry declarations once this batch commits (read-only view). */
    public List<String> getTradeSets() {
        return incoming.tradeSetIds();
    }

    /** Declarations this batch would put into {@code tradeSetId} (0 when the set is untouched). */
    public int countOf(String tradeSetId) {
        return incoming.countOf(tradeSetId);
    }

    /** Total declarations in this batch. */
    public int getTotal() {
        return incoming.total();
    }

    /**
     * Marks a trade set as no longer managed: at the commit point the adapter restores that
     * set to its vanilla baseline and drops the entries NekoJS injected into it.
     */
    public void declareObsolete(String tradeSetId) {
        plan.markObsoleteTradeSet(tradeSetId);
    }
}
