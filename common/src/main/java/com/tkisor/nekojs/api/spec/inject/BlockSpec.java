package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Each loader's `BlockExtension` must implement this shared block registry ID contract.
@RemapByPrefix("neko$")
@PlatformAvailability
public interface BlockSpec {

    /** Block registry id (for example "minecraft:stone"). */
    default String neko$getId() {
        throw new UnsupportedOperationException("BlockSpec.neko$getId not implemented");
    }
}
