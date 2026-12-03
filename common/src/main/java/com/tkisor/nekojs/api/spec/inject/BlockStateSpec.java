package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Cross-platform extension interface for `BlockState`.
///
/// Required on NeoForge and Fabric (`loaders = {"neoforge", "fabric"}`); not required on Cleanroom
/// 1.12.2, which has no matching extension for `IBlockState`.
///
/// Each NeoForge and Fabric `BlockStateExtension` must `extends BlockStateSpec`.
@RemapByPrefix("neko$")
@PlatformAvailability(loaders = {"neoforge", "fabric"})
public interface BlockStateSpec {

    /** Whether the block state belongs to the given tag (for example {@code minecraft:mineable/pickaxe}). */
    default boolean neko$hasTag(String tagLocation) {
        throw new UnsupportedOperationException("BlockStateSpec.neko$hasTag not implemented");
    }

    /**
     * Whether the block matches the given id or tag: a {@code #} prefix means a tag, anything else
     * must equal the block id exactly.
     */
    default boolean neko$is(String idOrTag) {
        throw new UnsupportedOperationException("BlockStateSpec.neko$is not implemented");
    }

    /** Block id (for example {@code minecraft:stone}). */
    default String neko$getId() {
        throw new UnsupportedOperationException("BlockStateSpec.neko$getId not implemented");
    }
}
