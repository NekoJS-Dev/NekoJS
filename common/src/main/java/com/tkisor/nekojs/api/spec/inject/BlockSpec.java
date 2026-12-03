package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Cross-platform extension interface for `Block`, required on every loader and Minecraft version.
///
/// Each platform's `BlockExtension` must `extends BlockSpec`.
///
/// `getId()` is safe to put in a spec: on NeoForge/Fabric the neko version is a no-arg instance
/// method while the native one is a static method taking one argument (different arity), and on
/// Cleanroom there is no instance `getId()` (that goes through `ForgeRegistries`).
@RemapByPrefix("neko$")
@PlatformAvailability
public interface BlockSpec {

    /** Block registry id (for example "minecraft:stone"). */
    default String neko$getId() {
        throw new UnsupportedOperationException("BlockSpec.neko$getId not implemented");
    }
}
