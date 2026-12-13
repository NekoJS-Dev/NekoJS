package com.tkisor.nekojs.wrapper.event.block;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Block;

/// `BlockEvents.farmlandTrample` fires after the trample checks pass, keyed by
/// the farmland block. Return `true` to prevent it from turning to dirt.
@Doc("Fired when an entity tramples farmland (BlockEvents.farmlandTrample).")
@Doc("Return true to prevent the farmland from turning to dirt.")
@Getter
public class BlockFarmlandTrampleEventJS {

    @Doc("The level the farmland is in.")
    private final Level level;

    @Doc("Position of the farmland block.")
    private final BlockPos pos;

    @Doc("Block state of the farmland block.")
    private final BlockState state;

    @Doc("The entity landing on the farmland.")
    private final Entity entity;

    @Doc("The fall distance of the landing entity.")
    private final float fallDistance;

    public BlockFarmlandTrampleEventJS(Level level, BlockPos pos, BlockState state,
                                       float fallDistance, Entity entity) {
        this.level = level;
        this.pos = pos;
        this.state = state;
        this.fallDistance = fallDistance;
        this.entity = entity;
    }

    @Doc("The farmland block.")
    public Block getBlock() {
        return state.getBlock();
    }
}
