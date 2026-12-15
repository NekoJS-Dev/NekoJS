package com.tkisor.nekojs.client.render;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;

/// A [CandidateDomainCollector] for persistent HUD and world renderers. Even an empty
/// batch must reach commit to retire the previous generation's renderers.
/// A failed or cancelled candidate leaves the active tables intact.
public final class ClientRenderDomainOwner implements CandidateDomainCollector {

    /** Collector identity, shared with the candidate plan and reported in structured reload failures
     * as {@code domain-collect:<id>}. */
    public static final String DOMAIN = ClientRenderRegistry.CANDIDATE_DOMAIN;

    @Override
    public String domain() {
        return DOMAIN;
    }

    /** CLIENT-only: renderer registration is visible only to client scripts. */
    @Override
    public ScriptType scriptType() {
        return ScriptType.CLIENT;
    }

    @Override
    public void collect(Handle handle) {
        ClientRenderRegistry.registerCandidateBatches(handle);
    }
}
