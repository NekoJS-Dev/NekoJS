//? if neoforge {
package com.tkisor.nekojs.event.level;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.Event;

/// Fires at the start of a server random tick for a block state that opts into random ticking.
public class RandomTickEvent extends Event {
    private final ServerLevel level;
    private final BlockPos pos;
    private final BlockState state;
    private final RandomSource random;

    public RandomTickEvent(ServerLevel level, BlockPos pos, BlockState state, RandomSource random) {
        this.level = level;
        this.pos = pos;
        this.state = state;
        this.random = random;
    }

    public ServerLevel getLevel() { return level; }
    public BlockPos getPos() { return pos; }
    public BlockState getState() { return state; }
    public RandomSource getRandom() { return random; }
    public Block getBlock() { return state.getBlock(); }
}
//?}
