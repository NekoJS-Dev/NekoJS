package com.tkisor.nekojs.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static com.tkisor.nekojs.SourceTrace.read;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that both loaders hook `BlockStateBase.randomTick` and retain
/// the ticking and listener guards. Blocks such as `CropBlock` override
/// `BlockBehaviour.randomTick` and bypass an injection into its default implementation.
class BlockRandomTickInjectionSiteTest {

    @Test
    void blockStateBaseFunnelExistsAndIsTheDispatchTargetForEveryBlock() throws NoSuchMethodException {
        Method funnel = BlockBehaviour.BlockStateBase.class
                .getMethod("randomTick", ServerLevel.class, BlockPos.class, RandomSource.class);
        assertFalse(Modifier.isAbstract(funnel.getModifiers()),
                "the injected funnel must be concrete on this node");
        for (Method method : BlockState.class.getDeclaredMethods()) {
            assertFalse(method.getName().equals("randomTick"),
                    "BlockState re-declaring randomTick would bypass the injected funnel");
        }
        assertNotNull(BlockBehaviour.BlockStateBase.class.getMethod("isRandomlyTicking"),
                "the isRandomlyTicking gate must be reachable on the funnel class");
    }

    @Test
    void vanillaRandomlyTickingBlocksOverrideTheInterfaceDefaultAway() throws NoSuchMethodException {
        Method vanillaOverride = CropBlock.class.getDeclaredMethod(
                "randomTick", BlockState.class, ServerLevel.class, BlockPos.class, RandomSource.class);
        assertFalse(Modifier.isAbstract(vanillaOverride.getModifiers()),
                "CropBlock is a vanilla randomly-ticking block that overrides the 4-arg method");
        assertNotNull(BlockBehaviour.class.getDeclaredMethod(
                "randomTick", BlockState.class, ServerLevel.class, BlockPos.class, RandomSource.class),
                "the old interface-default site exists on this node");
    }

    @Test
    void bothLoaderTwinsInjectAtTheFunnelWithTheSemanticsGuards() {
        String neoforge = read("src/main/java/com/tkisor/nekojs/mixin/BlockBehaviourMixin.java");
        assertRandomTickGuards("NeoForge", neoforge);
        assertFalse(neoforge.contains("@Mixin(net.minecraft.world.level.block.state.BlockBehaviour.class)"),
                "the old interface-default target made the event unreachable for vanilla blocks");
        assertRandomTickGuards("Fabric",
                read("src/fabric/java/com/tkisor/nekojs/fabric/mixin/MixinBlockBehaviourRandomTick.java"));
    }

    private static void assertRandomTickGuards(String loader, String source) {
        assertTrue(source.contains("@Mixin(BlockBehaviour.BlockStateBase.class)"),
                loader + " must target the BlockStateBase funnel");
        assertTrue(source.contains("hasListeners()"),
                loader + " must retain the no-listener fast path");
        assertTrue(source.contains("isRandomlyTicking()"),
                loader + " must dispatch only for randomly ticking blocks");
    }
}
