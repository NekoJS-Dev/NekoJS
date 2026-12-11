package com.tkisor.nekojs.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.tkisor.nekojs.fabric.event.FabricBlockEventBindingsV2;
import com.tkisor.nekojs.stage.StageGateEnforcer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.BlockTransformer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.FireChargeItem;
import net.minecraft.world.item.FlintAndSteelItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/// Fabric 26.3 tool block modification mixins.
///
/// Axe, shovel, and hoe block transforms are data-component driven via [BlockTransformer] in 26.3;
/// shears trimming and firestarter lighting remain item-class hooks.
public final class MixinToolBlockModification {

    private static final String USE_ON = "useOn(Lnet/minecraft/world/item/context/UseOnContext;)"
            + "Lnet/minecraft/world/InteractionResult;";
    private static final String CAN_LIGHT = "canLight(Lnet/minecraft/world/level/block/state/BlockState;)Z";

    private MixinToolBlockModification() {}

    @Mixin(BlockTransformer.class)
    public static abstract class Transformer {
        @ModifyExpressionValue(
                method = "transformBlock(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;",
                at = @At(
                        value = "INVOKE",
                        target = "Lnet/minecraft/world/level/levelgen/feature/stateproviders/BlockStateProvider;"
                                + "getOptionalState(Lnet/minecraft/world/level/LevelAccessor;"
                                + "Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)"
                                + "Lnet/minecraft/world/level/block/state/BlockState;"
                ),
                require = 1,
                allow = 1
        )
        private BlockState nekojs$allowBlockTransform(BlockState newState, UseOnContext context) {
            if (newState == null || context.getLevel().isClientSide()) {
                return newState;
            }
            Level level = context.getLevel();
            BlockPos pos = context.getClickedPos();
            BlockState currentState = level.getBlockState(pos);
            Player player = context.getPlayer();
            if (!StageGateEnforcer.allowToolModifyBlock(player, level, pos, currentState)
                    || FabricBlockEventBindingsV2.postToolModification(level, pos, currentState, player)) {
                return null;
            }
            return newState;
        }
    }

    @Mixin(ShearsItem.class)
    public static abstract class Shears {
        @ModifyExpressionValue(method = USE_ON, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/world/level/block/GrowingPlantHeadBlock;"
                        + "isMaxAge(Lnet/minecraft/world/level/block/state/BlockState;)Z"), require = 1, allow = 1)
        private boolean nekojs$skipTrimming(boolean maxAge, UseOnContext context, @Local BlockState state) {
            if (maxAge || context.getLevel().isClientSide()) {
                return maxAge;
            }
            Level level = context.getLevel();
            BlockPos pos = context.getClickedPos();
            Player player = context.getPlayer();
            return !StageGateEnforcer.allowToolModifyBlock(player, level, pos, state)
                    || FabricBlockEventBindingsV2.postToolModification(level, pos, state, player);
        }
    }

    @Mixin({FlintAndSteelItem.class, FireChargeItem.class})
    public static abstract class Igniters {
        @ModifyExpressionValue(method = USE_ON, at = {
                @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/CampfireBlock;" + CAN_LIGHT),
                @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/CandleBlock;" + CAN_LIGHT),
                @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/CandleCakeBlock;" + CAN_LIGHT)
        }, require = 3, allow = 3)
        private boolean nekojs$allowLighting(boolean canLight, UseOnContext context,
                                              @Local BlockState state, @Share("lightingDenied") LocalBooleanRef denied) {
            if (!canLight || context.getLevel().isClientSide()) {
                return canLight;
            }
            if (denied.get()) {
                return false;
            }
            Level level = context.getLevel();
            BlockPos pos = context.getClickedPos();
            Player player = context.getPlayer();
            boolean allowed = StageGateEnforcer.allowToolModifyBlock(player, level, pos, state)
                    && !FabricBlockEventBindingsV2.postToolModification(level, pos, state, player);
            denied.set(!allowed);
            return allowed;
        }
    }
}
