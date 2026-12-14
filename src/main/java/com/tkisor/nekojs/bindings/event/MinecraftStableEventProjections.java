//~ mc_legacy_api
package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.StableEntityEvent;
import com.tkisor.nekojs.api.event.StableItemEvent;
import com.tkisor.nekojs.api.event.StablePlayerEvent;
import com.tkisor.nekojs.api.event.StablePlayerItemEvent;
import com.tkisor.nekojs.api.event.StableServerTickEvent;
import com.tkisor.nekojs.wrapper.entity.StableEntities;
import java.util.function.Function;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.jetbrains.annotations.ApiStatus;

/// Vanilla selector and snapshot rules shared by the server-safe loader projections.
@ApiStatus.Internal
public final class MinecraftStableEventProjections {
    private MinecraftStableEventProjections() {}

    /// Each loader posts its own event. Only the stable view snapshots the server tick.
    public static <E> EventBusJS<E, Void> serverTickPost(
            EventGroup group, Class<E> eventType, Function<E, MinecraftServer> server) {
        return group.server("tickPost", eventType, api -> {
            api.versioned();
            api.stable().when(event -> server.apply(event).isSameThread())
                    .view(StableServerTickEvent.class,
                            event -> new StableServerTickEvent(server.apply(event).getTickCount()))
                    .scriptTypes(ScriptType.SERVER);
        });
    }

    public static Identifier parseSelectorId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4057] Event selector id must not be blank");
        }
        String trimmed = raw.trim();
        return trimmed.contains(":")
                ? Identifier.parse(trimmed)
                : Identifier.fromNamespaceAndPath("minecraft", trimmed);
    }

    private static <T> T resolve(Registry<T> registry, String id, String kind) {
        return registry.getOptional(parseSelectorId(id))
                .orElseThrow(() -> new IllegalArgumentException("[NEKO-4057] Unknown " + kind + " selector: " + id));
    }

    public static Block resolveBlockSelector(String id) {
        return resolve(BuiltInRegistries.BLOCK, id, "block");
    }

    public static Item resolveItemSelector(String id) {
        return resolve(BuiltInRegistries.ITEM, id, "item");
    }

    public static EntityType<?> resolveEntityTypeSelector(String id) {
        return resolve(BuiltInRegistries.ENTITY_TYPE, id, "entity type");
    }

    public static BlockEntityType<?> resolveBlockEntityTypeSelector(String id) {
        return resolve(BuiltInRegistries.BLOCK_ENTITY_TYPE, id, "block entity type");
    }

    public static String dimensionOf(LevelAccessor access) {
        return access instanceof Level lvl && lvl.dimension() != null
                ? lvl.dimension().identifier().toString()
                : "";
    }

    /// A replacement player can share the original player's UUID without being the same instance.
    public static StablePlayerEvent playerSnapshot(Player player, Player originalPlayer, Entity target) {
        var original = StableEntities.wrap(originalPlayer == player ? null : originalPlayer);
        var interactionTarget = StableEntities.wrap(target);
        if (player == null) {
            return new StablePlayerEvent("", "", "", 0.0, 0.0, 0.0, null, original, interactionTarget);
        }
        return new StablePlayerEvent(
                player.getScoreboardName(),
                player.getStringUUID(),
                dimensionOf(player.level()),
                player.getX(),
                player.getY(),
                player.getZ(),
                StableEntities.wrap(player),
                original,
                interactionTarget);
    }

    private static String itemId(ItemStack stack) {
        return stack == null || stack.isEmpty()
                ? "minecraft:air"
                : String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    /// A tooltip may retain its viewer without exposing a name or a dimension.
    public static StableItemEvent itemSnapshot(
            ItemStack stack, String actorName, String dimension, Entity actor, Entity target) {
        return new StableItemEvent(itemId(stack), stack == null ? 0 : stack.getCount(), actorName, dimension,
                StableEntities.wrap(actor), StableEntities.wrap(target));
    }

    public static StablePlayerItemEvent playerItem(Player player, ItemStack stack) {
        String itemId = itemId(stack);
        int count = stack == null ? 0 : stack.getCount();
        return new StablePlayerItemEvent(
                player == null ? "" : player.getScoreboardName(),
                player == null ? "" : player.getStringUUID(),
                itemId,
                count,
                StableEntities.wrap(player));
    }

    public static StableEntityEvent entityEvent(
            Entity entity, LevelAccessor level, float amount, DamageSource source) {
        var sourceEntity = StableEntities.wrap(source == null ? null : source.getEntity());
        var directSourceEntity = StableEntities.wrap(source == null ? null : source.getDirectEntity());
        if (entity == null) {
            return new StableEntityEvent("", "", "", 0.0, 0.0, 0.0, amount, null, sourceEntity, directSourceEntity);
        }
        Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return new StableEntityEvent(
                key == null ? "" : key.toString(),
                entity.getStringUUID(),
                dimensionOf(level),
                entity.getX(),
                entity.getY(),
                entity.getZ(),
                amount,
                StableEntities.wrap(entity),
                sourceEntity,
                directSourceEntity);
    }
}
