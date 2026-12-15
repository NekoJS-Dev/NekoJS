package com.tkisor.nekojs.wrapper.event.block;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.PortalShape;

/// `BlockEvents.portalSpawn` exposes the [PortalShape] before portal blocks are
/// placed. Return `true` to prevent placement. On Fabric the versioned event uses
/// `minecraft:nether_portal` as its key and excludes destination portals created
/// automatically during dimension travel.
@Doc("Fired when a nether portal is about to be created (BlockEvents.portalSpawn).")
@Doc("Return true to cancel the portal creation.")
@Getter
public class BlockPortalSpawnEventJS {

    @Doc("The level the portal is being created in.")
    private final LevelAccessor level;

    @Doc("Position of the portal (bottom-left corner of the shape).")
    private final BlockPos pos;

    @Doc("Block state of the nether portal blocks about to be placed.")
    private final BlockState state;

    @Doc("The portal shape (vanilla PortalShape; axis, width, height, frame info).")
    private final PortalShape portalSize;

    public BlockPortalSpawnEventJS(LevelAccessor level, BlockPos pos, BlockState state, PortalShape portalSize) {
        this.level = level;
        this.pos = pos;
        this.state = state;
        this.portalSize = portalSize;
    }

    @Doc("The portal block (minecraft:nether_portal).")
    public Block getBlock() {
        return state.getBlock();
    }
}
