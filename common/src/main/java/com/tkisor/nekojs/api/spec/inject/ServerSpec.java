package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;
import com.tkisor.nekojs.api.stage.StageHandle;

/// Shared `MinecraftServer` extension contract. [#neko$data()] returns `Object` to keep
/// platform types out of `common`; implementations may narrow the return type.
@RemapByPrefix("neko$")
@PlatformAvailability(loaders = {"neoforge", "fabric"})
public interface ServerSpec {

    /** In-memory data container attached to this server. */
    default Object neko$data() {
        throw new UnsupportedOperationException("ServerSpec.neko$data not implemented");
    }

    /** Returns the server-wide stage handle attached to this server. */
    default StageHandle neko$getStages() {
        throw new UnsupportedOperationException("ServerSpec.neko$getStages not implemented");
    }
}
