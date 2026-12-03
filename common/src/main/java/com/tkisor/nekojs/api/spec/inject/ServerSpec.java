package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;
import com.tkisor.nekojs.api.stage.StageHandle;

/// Cross-platform extension specification for `MinecraftServer`.
///
/// Required on NeoForge and Fabric (`loaders = {"neoforge", "fabric"}`); not required on Cleanroom
/// 1.12.2, which has no matching server extension.
///
/// Every NeoForge and Fabric `ServerExtension` must `extends ServerSpec`.
///
/// [#neko$data()] returns `Object` (NeoForge and Fabric return `AttachedData<MinecraftServer>`);
/// each platform overrides it with a covariant return type, and the spec names no concrete type to
/// stay within the `common` constraints.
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
