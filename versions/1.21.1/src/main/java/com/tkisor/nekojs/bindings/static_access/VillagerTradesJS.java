// 1.21.1 uses static VillagerTrades pools rather than the reloadable registries on 26.x.
package com.tkisor.nekojs.bindings.static_access;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.core.villager.VillagerTradeDomainState;
import com.tkisor.nekojs.core.villager.VillagerTradeQuerySurface;
import com.tkisor.nekojs.core.villager.VillagerTradesFacade;
import graal.graalvm.polyglot.Context;

/// Read-only view of the last committed villager and wandering trader declarations.
/// Add trades through `ServerEvents.tradeDeclaration`.
@Doc("Static binding 'VillagerTrades': read-only query over the trades the last committed generation declared. Declare trades with ServerEvents.tradeDeclaration.")
public class VillagerTradesJS {

    /// Returns a generation-bound snapshot. Until [VillagerTradesFacade] has an installed state,
    /// `status` is `STALE` with an `unavailable:` reason, distinct from an active snapshot
    /// with zero trades.
    @Doc("Returns a read-only, generation-bound snapshot: status ('ACTIVE' / 'STALE' / 'NOT_INITIALIZED'), generation, adapterId, total, tradeSetIds, unrestoredListingKeys and retiredListingKeys. A stale token answers with empty values instead of another generation's data.")
    @Return("read-only query result (never a live registry view)")
    public VillagerTradeQuerySurface query() {
        VillagerTradeDomainState state = VillagerTradesFacade.stateOrNull();
        if (state == null) {
            return VillagerTradeQuerySurface.unavailable(VillagerTradesFacade.unavailableReason());
        }
        return state.query(Context.getCurrent());
    }

    /** Developer-facing summary of {@link #query()} (diagnostics; no structured members needed). */
    @Doc("Developer-facing one-line summary of query(), for diagnostics and logs.")
    @Return("human-readable summary line")
    public String describe() {
        return query().describe();
    }
}
