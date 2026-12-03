package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Cross-platform extension interface for `Item`, required on every loader and Minecraft version.
///
/// Each platform's `ItemExtension` must `extends ItemSpec`.
///
/// `getId()` is safe to put in a spec: on NeoForge/Fabric the neko version is a no-arg instance
/// method while the native one is a static method taking one argument (different arity), and
/// Cleanroom has no instance `getId()` at all.
@RemapByPrefix("neko$")
@PlatformAvailability
public interface ItemSpec {

    /** Item registry id (for example "minecraft:stone"). */
    default String neko$getId() {
        throw new UnsupportedOperationException("ItemSpec.neko$getId not implemented");
    }
}
