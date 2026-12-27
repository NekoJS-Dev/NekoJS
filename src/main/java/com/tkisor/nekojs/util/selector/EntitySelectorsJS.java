package com.tkisor.nekojs.util.selector;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/// Builds and runs read-only entity queries against a `ServerLevel` for server and test scripts.
///
/// [#builder()] and [#create] start with players only. Non-player type filters and tag filters
/// do not widen the selection. To include non-players, start with [#allEntities()],
/// [#nearestEntity()] or [#randomEntity()].
///
/// The anchor defaults to `(0, 0, 0)` and determines distance, volume and proximity ordering.
/// The builder's `x()`, `y()` and `z()` override individual coordinates.
///
/// ```js
/// // Find up to five cows within 32 blocks of the player, nearest first.
/// const selector = EntitySelectors.allEntities().type("minecraft:cow")
///     .distance(0, 32).orderNearest().limit(5).create();
/// const cows = EntitySelectors.find(level, selector, player.x, player.y, player.z);
/// ```
public class EntitySelectorsJS {

    /// Configures a player-based selector, for example `EntitySelectors.create(b => b.limit(5))`.
    public EntitySelector create(Consumer<EntitySelectorBuilderJS> config) {
        if (config == null) {
            throw new IllegalArgumentException("EntitySelectors.create: config must not be null");
        }
        var builder = new EntitySelectorBuilderJS();
        config.accept(builder);
        return builder.create();
    }

    /// Returns a builder that selects players by default.
    public EntitySelectorBuilderJS builder() {
        return new EntitySelectorBuilderJS();
    }

    /** All players ({@code @a}). */
    public EntitySelectorBuilderJS allPlayers() {
        return EntitySelectorBuilderJS.allPlayers();
    }

    /** All entities, players included ({@code @e}). */
    public EntitySelectorBuilderJS allEntities() {
        return EntitySelectorBuilderJS.allEntities();
    }

    /** The nearest player ({@code @p}). */
    public EntitySelectorBuilderJS nearestPlayer() {
        return EntitySelectorBuilderJS.nearestPlayer();
    }

    /** The nearest entity, players included. */
    public EntitySelectorBuilderJS nearestEntity() {
        return EntitySelectorBuilderJS.nearestEntity();
    }

    /** A random player ({@code @r}). */
    public EntitySelectorBuilderJS randomPlayer() {
        return EntitySelectorBuilderJS.randomPlayer();
    }

    /** A random entity, players included. */
    public EntitySelectorBuilderJS randomEntity() {
        return EntitySelectorBuilderJS.randomEntity();
    }

    /**
     * Runs a selector in the given level and returns the matching entities, players included.
     * A selector built with {@code includesEntities=false} only finds players. The anchor
     * defaults to {@code (0, 0, 0)}.
     */
    public List<? extends Entity> find(ServerLevel level, EntitySelector selector) {
        return find(level, selector, 0, 0, 0);
    }

    /** Runs a selector in the given level with anchor {@code (x, y, z)}, used for distance and
     * volume selection. */
    public List<? extends Entity> find(ServerLevel level, EntitySelector selector, double x, double y, double z) {
        if (level == null) {
            throw new IllegalArgumentException("EntitySelectors.find: level must not be null");
        }
        if (selector == null) {
            throw new IllegalArgumentException("EntitySelectors.find: selector must not be null");
        }
        CommandSourceStack source = level.getServer().createCommandSourceStack()
                .withLevel(level)
                .withPosition(new Vec3(x, y, z));
        try {
            return selector.findEntities(source);
        } catch (Exception e) {
            // Preserve the cause while identifying the failed script entry point.
            throw new IllegalStateException("EntitySelectors.find: entity selector query failed", e);
        }
    }

    static List<Predicate<Entity>> snapshotPredicates(
            List<Predicate<Entity>> predicates, boolean includesEntities, EntityType<?> type) {
        // Vanilla only consults the type index for entity searches. Player
        // queries need the same restriction in their predicate list.
        if (includesEntities || type == null) return List.copyOf(predicates);
        var filters = new ArrayList<>(predicates);
        filters.add(entity -> entity.getType() == type);
        return List.copyOf(filters);
    }

    /// Creates an entity type tag key without checking whether a data pack defines the tag.
    ///
    /// @throws IllegalArgumentException if `tagId` is `null`
    static TagKey<EntityType<?>> resolveEntityTypeTag(String tagId) {
        if (tagId == null) {
            throw new IllegalArgumentException("EntitySelectors.typeTag: tag must not be null");
        }
        return TagKey.create(Registries.ENTITY_TYPE, Identifier.parse(tagId));
    }
}
