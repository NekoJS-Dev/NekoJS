package com.tkisor.nekojs.wrapper.event.block;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/// Fabric payload for `BlockEvents.placed` and `BlockEvents.entityPlaced`.
/// The versioned hooks cover player block-item placement and enderman placement.
/// Cancelling prevents the write; an enderman keeps its carried block.
///
/// Fabric filters by [#getBlock()]. NeoForge filters by the native event's
/// `getState().getBlock()`, which can differ from the block being placed.
@Doc("Fired when an entity places a block (BlockEvents.placed / entityPlaced).")
@Doc("26.x fact: on both loaders this only fires for enderman placements.")
@Doc("Return true to cancel the placement (the entity keeps the carried block).")
@Getter
public class BlockPlacedEventJS {

    @Doc("The level the block is placed in.")
    private final Level level;

    @Doc("Position the block is placed at.")
    private final BlockPos pos;

    @Doc("The block state being placed.")
    private final BlockState state;

    @Doc("Block state the placement rests against (the floor).")
    private final BlockState placedAgainst;

    @Doc("The entity placing the block.")
    private final Entity entity;

    public BlockPlacedEventJS(Level level, BlockPos pos, BlockState state,
                              BlockState placedAgainst, Entity entity) {
        this.level = level;
        this.pos = pos;
        this.state = state;
        this.placedAgainst = placedAgainst;
        this.entity = entity;
    }

    @Doc("The block being placed.")
    public Block getBlock() {
        return state.getBlock();
    }
}
