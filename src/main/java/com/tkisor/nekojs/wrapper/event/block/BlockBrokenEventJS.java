package com.tkisor.nekojs.wrapper.event.block;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Block;

/// Loader-neutral payload for `BlockEvents.broken`. Return `true` to cancel the break.
/// Experience drops are omitted because not all supported versions expose them.
@Doc("Fired when a block is broken (BlockEvents.broken). Listeners are dispatched by block id.")
@Doc("Return true to cancel the break.")
@Getter
public class BlockBrokenEventJS {

    @Doc("The level the block was broken in.")
    private final LevelAccessor level;

    @Doc("Position of the broken block.")
    private final BlockPos pos;

    @Doc("Block state before the break.")
    private final BlockState state;

    @Doc("The player breaking the block.")
    private final Player player;

    public BlockBrokenEventJS(LevelAccessor level, BlockPos pos, BlockState state, Player player) {
        this.level = level;
        this.pos = pos;
        this.state = state;
        this.player = player;
    }

    @Doc("The block that was broken.")
    public Block getBlock() {
        return state.getBlock();
    }
}
