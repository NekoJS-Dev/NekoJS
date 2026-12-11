package com.tkisor.nekojs.bindings.event;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BannerItem;
//? if <26.3 {
import net.minecraft.world.item.BedItem;
//?}
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.GameMasterBlockItem;
import net.minecraft.world.item.HangingSignItem;
//? if >=26.4 {
/*import net.minecraft.world.item.PlaceOnFluidBlockItem;
*///?} else {
import net.minecraft.world.item.PlaceOnWaterBlockItem;
//?}
import net.minecraft.world.item.PlayerHeadItem;
import net.minecraft.world.item.ScaffoldingBlockItem;
//? if <26.3 {
import net.minecraft.world.item.SignItem;
//?}
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SmallDripleafBlock;
import net.minecraft.world.level.block.TallFlowerBlock;
import net.minecraft.world.level.block.state.BlockState;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

public final class StableBlockPlacement {
    private StableBlockPlacement() {}

    public static boolean shouldCancel(BlockItem item, BlockPlaceContext context, BlockState state) {
        return shouldCancel(
                item,
                context,
                state,
                BuiltInRegistries.ITEM.getKey(item),
                BuiltInRegistries.BLOCK.getKey(state.getBlock()),
                BlockEvents::hasStablePlacementListeners,
                BlockEvents::postStablePlacement);
    }

    static boolean shouldCancel(
            BlockItem item,
            BlockPlaceContext context,
            BlockState state,
            Object itemId,
            Object blockId,
            BooleanSupplier hasListeners,
            Predicate<Attempt> poster) {
        Level level = context.getLevel();
//? if >=26.4 {
/*        if (level.isClientSide() || !hasListeners.getAsBoolean()) return false;
*///?} else {
        if (level.isClientSide() || level.isDebug() || !hasListeners.getAsBoolean()) return false;
//?}

        Class<?> itemType = item.getClass();
        Class<?> blockType = state.getBlock().getClass();
        BlockPos pos = context.getClickedPos();
        Player actor = context.getPlayer();
        if (!level.isInWorldBounds(pos)) return false;

        BlockPos secondary = null;
//? if >=26.3 {
/*        if (itemType == BlockItem.class && blockType == BedBlock.class) {
*///?} else {
        if (itemType == BedItem.class && blockType == BedBlock.class) {
//?}
            secondary = pos.relative(state.getValue(BedBlock.FACING));
        } else if (itemType == DoubleHighBlockItem.class && (blockType == DoorBlock.class
                || blockType == DoublePlantBlock.class || blockType == SmallDripleafBlock.class
                || blockType == TallFlowerBlock.class)) {
            secondary = pos.above();
        } else if (actor == null || !isSingleBlockItem(itemType)) {
            return false;
        }
        if (secondary != null && !level.isInWorldBounds(secondary)) return false;

        if (itemId == null || blockId == null) return false;

        return poster.test(new Attempt(level, pos.immutable(), secondary, state,
                context.getClickedFace(), actor));
    }

    private static boolean isSingleBlockItem(Class<?> type) {
        return type == BlockItem.class || type == StandingAndWallBlockItem.class || type == BannerItem.class
                || type == GameMasterBlockItem.class || type == HangingSignItem.class
//? if >=26.4 {
/*                || type == PlaceOnFluidBlockItem.class
                || type == PlayerHeadItem.class || type == ScaffoldingBlockItem.class;
*///?} elif >=26.3 {
/*                || type == PlaceOnWaterBlockItem.class
                || type == PlayerHeadItem.class || type == ScaffoldingBlockItem.class;
*///?} else {
                || type == PlaceOnWaterBlockItem.class
                || type == PlayerHeadItem.class || type == ScaffoldingBlockItem.class || type == SignItem.class;
//?}
    }

    public record Attempt(Level level, BlockPos pos, BlockPos secondary, BlockState state, Direction face, Entity actor) {}
}
