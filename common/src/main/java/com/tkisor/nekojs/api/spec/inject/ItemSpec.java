package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Each platform's `ItemExtension` must extend this Spec.
/// The no-argument instance method `getId()` is distinct from the native static `getId(Item)`.
@RemapByPrefix("neko$")
@PlatformAvailability
public interface ItemSpec {

    /** Item registry id (for example "minecraft:stone"). */
    default String neko$getId() {
        throw new UnsupportedOperationException("ItemSpec.neko$getId not implemented");
    }
}
