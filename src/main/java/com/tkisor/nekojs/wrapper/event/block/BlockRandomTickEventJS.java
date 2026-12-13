package com.tkisor.nekojs.wrapper.event.block;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/// Non-cancellable `BlockEvents.randomTick` notification with `level`, `pos`, `state` and `random`.
/// The hook checks `isRandomlyTicking()` at the block-state entry point, before dispatch
/// to a block's own override of the random-tick method.
@Doc("Fired when a block gets a random tick (crop growth, leaf decay, etc).")
@Getter
public class BlockRandomTickEventJS {

    @Doc("The server level the block ticks in.")
    private final ServerLevel level;

    @Doc("Position of the ticking block.")
    private final BlockPos pos;

    @Doc("Block state of the ticking block.")
    private final BlockState state;

    @Doc("The level's random source.")
    private final RandomSource random;

    public BlockRandomTickEventJS(ServerLevel level, BlockPos pos,
                                  BlockState state, RandomSource random) {
        this.level = level;
        this.pos = pos;
        this.state = state;
        this.random = random;
    }

    @Doc("The ticking block.")
    public Block getBlock() {
        return state.getBlock();
    }
}
