package com.tkisor.nekojs.wrapper.event.block;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/// Fabric payload for the server-side `BlockEvents.fluidPlaced` event. Returning `true` cancels
/// this placement.
///
/// On 26.x, Fabric's versioned event covers stone, obsidian, cobblestone and basalt conversions,
/// plus brittle ice in 26.4. The stable event also covers fire spread from lava. NeoForge uses
/// the native `FluidPlaceBlockEvent` for its versioned event, including lava fire spread.
@Doc("Fired when a fluid hardens into a block (obsidian, cobblestone, basalt, stone).")
@Doc("Return true to prevent the conversion (the fluid keeps flowing).")
@Getter
public class BlockFluidPlacedEventJS {

    @Doc("The level the conversion happens in.")
    private final LevelAccessor level;

    @Doc("Position of the fluid that hardens.")
    private final BlockPos pos;

    @Doc("The block state the fluid converts into.")
    private final BlockState newState;

    @Doc("The fluid block state being replaced.")
    private final BlockState oldState;

    public BlockFluidPlacedEventJS(LevelAccessor level, BlockPos pos,
                                   BlockState newState, BlockState oldState) {
        this.level = level;
        this.pos = pos;
        this.newState = newState;
        this.oldState = oldState;
    }

    @Doc("The block the fluid hardens into.")
    public Block getBlock() {
        return newState.getBlock();
    }
}
