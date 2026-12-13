//? if >=26 {
// The redstone Orientation type is unavailable on 1.21.1.
package com.tkisor.nekojs.wrapper.event.block;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.redstone.Orientation;

/// Fabric's versioned `BlockEvents.neighborNotify` fires once per notified neighbor.
/// `pos` and `state` identify the recipient, `sourceBlock` the origin. The update
/// provides an optional `orientation` rather than a set of directions. Returning
/// `true` cancels only this notification.
///
/// The stable event instead uses the origin position and can cancel the whole update.
@Doc("Fired when a block is notified of a neighbor change (BlockEvents.neighborNotify).")
@Doc("Return true to cancel the neighbor notification.")
@Getter
public class BlockNeighborNotifyEventJS {

    @Doc("The level the update happened in.")
    private final Level level;

    @Doc("Position of the notified block (its neighbor changed).")
    private final BlockPos pos;

    @Doc("Current block state at the notified position.")
    private final BlockState state;

    @Doc("The source block that changed (26.x-level info; NeoForge getNotifiedSides has no 26.x equivalent).")
    private final Block sourceBlock;

    @Doc("Orientation of the notification (26.x redstone Orientation; replaces the direction set).")
    private final Orientation orientation;

    @Doc("Whether the redstone update is forced (skips the vanilla neighbor-linking filter).")
    private final boolean forceRedstoneUpdate;

    public BlockNeighborNotifyEventJS(Level level, BlockPos pos, BlockState state, Block sourceBlock,
                                      Orientation orientation, boolean forceRedstoneUpdate) {
        this.level = level;
        this.pos = pos;
        this.state = state;
        this.sourceBlock = sourceBlock;
        this.orientation = orientation;
        this.forceRedstoneUpdate = forceRedstoneUpdate;
    }

    @Doc("The notified block.")
    public Block getBlock() {
        return state.getBlock();
    }
}
//?}
