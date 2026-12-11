//~ mc_legacy_api
package com.tkisor.nekojs.bindings.event;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateHolder;
import net.minecraft.world.level.dimension.DimensionType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import com.tkisor.nekojs.testfixture.IsolatedNativeLoaderMetadata;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies that [StableBlockPlacement] accepts non-vanilla namespaces for standard [BlockItem]
/// placements while continuing to skip custom [BlockItem] subclasses and missing registry ids.
// Native vanilla bootstrap must not share the ordinary suite's partial bootstrap JVM.
@Tag("platform-gate")
class StableBlockPlacementTest {

    @Test
    void nonMinecraftNamespaceStandardBlockItemTriggersStablePlacementWhileSubclassIsSkipped() throws Exception {
        ServerLevel level;
        Player actor;
        Block block;
        BlockState state;
        BlockItem standardItem;
        BlockItem customSubclassItem;
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            level = allocate(ServerLevel.class);
            actor = allocate(ServerPlayer.class);
            block = allocate(Block.class);
            state = allocate(BlockState.class);
            standardItem = allocate(BlockItem.class);
            customSubclassItem = allocate(CustomBlockItem.class);
        }
        setField(Level.class, level, "isClientSide", false);
//? if <26.4 {
        setField(Level.class, level, "isDebug", false);
//?}
        setField(Level.class, level, "dimensionTypeRegistration", Holder.direct(createDimensionType()));

        BlockPos pos = new BlockPos(0, 64, 0);
        BlockPlaceContext context = createPlaceContext(level, actor, pos, Direction.UP);
        setField(StateHolder.class, state, "owner", block);

        Identifier moddedId = Identifier.fromNamespaceAndPath("mymod", "custom_stone");
        List<StableBlockPlacement.Attempt> posted = new ArrayList<>();

        assertTrue(StableBlockPlacement.shouldCancel(
                standardItem, context, state, moddedId, moddedId, () -> true, attempt -> {
                    posted.add(attempt);
                    return true;
                }), "Standard BlockItem in a modded namespace must trigger stable placement");
        assertEquals(1, posted.size());
        assertEquals(pos, posted.getFirst().pos());

        assertFalse(StableBlockPlacement.shouldCancel(
                customSubclassItem, context, state, moddedId, moddedId, () -> true, attempt -> {
                    posted.add(attempt);
                    return true;
                }), "Custom BlockItem subclasses must still be skipped");
        assertEquals(1, posted.size());

        assertFalse(StableBlockPlacement.shouldCancel(
                standardItem, context, state, null, moddedId, () -> true, attempt -> {
                    posted.add(attempt);
                    return true;
                }), "Null item id must return false");
        assertFalse(StableBlockPlacement.shouldCancel(
                standardItem, context, state, moddedId, null, () -> true, attempt -> {
                    posted.add(attempt);
                    return true;
                }), "Null block id must return false");
        assertEquals(1, posted.size());
    }

    private static final class CustomBlockItem extends BlockItem {
        private CustomBlockItem(Block block, Item.Properties properties) {
            super(block, properties);
        }
    }

    private static DimensionType createDimensionType() throws Exception {
        RecordComponent[] components = DimensionType.class.getRecordComponents();
        Class<?>[] paramTypes = new Class<?>[components.length];
        Object[] args = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            paramTypes[i] = components[i].getType();
            String name = components[i].getName();
            if ("minY".equals(name)) {
                args[i] = -64;
            } else if ("height".equals(name) || "logicalHeight".equals(name)) {
                args[i] = 384;
            } else if (paramTypes[i] == boolean.class) {
                args[i] = false;
            } else if (paramTypes[i] == int.class) {
                args[i] = 0;
            } else if (paramTypes[i] == double.class) {
                args[i] = 1.0;
            } else if (paramTypes[i] == float.class) {
                args[i] = 0.0f;
            } else {
                args[i] = null;
            }
        }
        var ctor = DimensionType.class.getDeclaredConstructor(paramTypes);
        ctor.setAccessible(true);
        return ctor.newInstance(args);
    }

    private static BlockPlaceContext createPlaceContext(
            ServerLevel level, Player actor, BlockPos pos, Direction face) throws Exception {
        BlockPlaceContext context = allocate(BlockPlaceContext.class);
        Class<?> useOnContext = BlockPlaceContext.class.getSuperclass();
        setField(useOnContext, context, "level", level);
        setField(useOnContext, context, "player", actor);
        setField(useOnContext, context, "hitResult",
                new BlockHitResult(
                        Vec3.atCenterOf(pos), face, pos, false));
        setField(BlockPlaceContext.class, context, "relativePos", pos);
        setField(BlockPlaceContext.class, context, "replaceClicked", true);
        return context;
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        return (T) ((Unsafe) unsafeField.get(null)).allocateInstance(type);
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
