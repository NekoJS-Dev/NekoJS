package com.tkisor.nekojs.util.selector;

import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.advancements.critereon.MinMaxBounds;
import java.util.function.Function;

/// Fluent {@link EntitySelector} builder for `EntitySelectors`, ported from Katton's
/// EntitySelectorBuilder. Bounds and ordering follow {@link EntitySelectorParser}.
/// Scores, advancements, NBT and loot predicates are unsupported. Built selectors use
/// `usesSelector=false`, so vanilla selector permission checks do not run.
public class EntitySelectorBuilderJS {

    private int maxResults = 0;
    private boolean includesEntities = false;
    private boolean worldLimited = false;
    private MinMaxBounds.Doubles distance;
    private Double x;
    private Double y;
    private Double z;
    private Double deltaX;
    private Double deltaY;
    private Double deltaZ;
    private final List<Predicate<Entity>> predicates = new ArrayList<>();
    private BiConsumer<Vec3, List<? extends Entity>> order = EntitySelector.ORDER_ARBITRARY;
    private EntityType<?> type;

    /// Filters by entity type, excluding matches when `inverse` is true. Only a player filter
    /// changes scope. A non-player filter cannot broaden a player-only selection; start with
    /// `allEntities()` to include non-players.
    public EntitySelectorBuilderJS type(String entityTypeId, boolean inverse) {
        EntityType<?> resolved = entityType(entityTypeId);
        if (inverse) {
            predicates.add(entity -> entity.getType() != resolved);
            if (isPlayerType(resolved)) {
                this.includesEntities = true;
            }
        } else {
            this.type = resolved;
            if (isPlayerType(resolved)) {
                this.includesEntities = false;
            }
        }
        return this;
    }

    /** Filters by entity type (positive match). */
    public EntitySelectorBuilderJS type(String entityTypeId) {
        return type(entityTypeId, false);
    }

    /// Filters the existing selection by entity type tag, excluding matches when `inverse`
    /// is true. Unlike a player filter in {@link #type}, this never changes the candidate set's
    /// scope. See {@link EntitySelectorsJS#resolveEntityTypeTag} for unknown tags.
    public EntitySelectorBuilderJS typeTag(String tagId, boolean inverse) {
        var tag = EntitySelectorsJS.resolveEntityTypeTag(tagId);
        Predicate<Entity> predicate = entity -> entity.getType().is(tag) != inverse;
        predicates.add(predicate);
        return this;
    }

    /** Filters by entity tag (positive match). */
    public EntitySelectorBuilderJS typeTag(String tagId) {
        return typeTag(tagId, false);
    }

    /** Selects only living entities. */
    public EntitySelectorBuilderJS isAlive() {
        predicates.add(Entity::isAlive);
        return this;
    }

    /** AABB anchor point (corresponds to vanilla {@code x=} parameter); enables world restriction. */
    public EntitySelectorBuilderJS x(double x) {
        this.x = x;
        this.worldLimited = true;
        return this;
    }

    public EntitySelectorBuilderJS y(double y) {
        this.y = y;
        this.worldLimited = true;
        return this;
    }

    public EntitySelectorBuilderJS z(double z) {
        this.z = z;
        this.worldLimited = true;
        return this;
    }

    /** AABB dimensions (corresponds to vanilla {@code dx=} parameter, negative values extend downwards); enables world restriction. */
    public EntitySelectorBuilderJS dx(double deltaX) {
        this.deltaX = deltaX;
        this.worldLimited = true;
        return this;
    }

    public EntitySelectorBuilderJS dy(double deltaY) {
        this.deltaY = deltaY;
        this.worldLimited = true;
        return this;
    }

    public EntitySelectorBuilderJS dz(double deltaZ) {
        this.deltaZ = deltaZ;
        this.worldLimited = true;
        return this;
    }

    /** Distance interval (Euclidean distance from anchor to target's feet); enables world restriction. */
    public EntitySelectorBuilderJS distance(double minDistance, double maxDistance) {
        if (minDistance < 0 || maxDistance < 0) {
            throw new IllegalArgumentException("EntitySelectors.distance: distance cannot be negative");
        }
        if (minDistance > maxDistance) {
            throw new IllegalArgumentException("EntitySelectors.distance: min distance cannot be greater than max distance");
        }
        this.distance = MinMaxBounds.Doubles.between(minDistance, maxDistance);
        this.worldLimited = true;
        return this;
    }

    /** Distance maximum limit ({@code distance(0, max)}). */
    public EntitySelectorBuilderJS distanceBelow(double maxDistance) {
        if (maxDistance < 0) {
            throw new IllegalArgumentException("EntitySelectors.distanceBelow: distance cannot be negative");
        }
        this.distance = MinMaxBounds.Doubles.atMost(maxDistance);
        this.worldLimited = true;
        return this;
    }

    /** Distance minimum limit. */
    public EntitySelectorBuilderJS distanceAbove(double minDistance) {
        if (minDistance < 0) {
            throw new IllegalArgumentException("EntitySelectors.distanceAbove: distance cannot be negative");
        }
        this.distance = MinMaxBounds.Doubles.atLeast(minDistance);
        this.worldLimited = true;
        return this;
    }

    /** Filters by name (scoreboard name); inverts selection if inverse is true. */
    public EntitySelectorBuilderJS name(String name, boolean inverse) {
        predicates.add(entity -> entity.getScoreboardName().equals(name) != inverse);
        return this;
    }

    public EntitySelectorBuilderJS name(String name) {
        return name(name, false);
    }

    /** Filters by game mode ({@code survival|creative|adventure|spectator}); naturally excludes non-players. */
    public EntitySelectorBuilderJS gamemode(String gamemodeName, boolean inverse) {
        GameType gamemode = GameType.byName(gamemodeName.toLowerCase(Locale.ROOT));
        if (gamemode == GameType.DEFAULT_MODE && !"survival".equalsIgnoreCase(gamemodeName)) {
            throw new IllegalArgumentException("EntitySelectors.gamemode: unknown gamemode: " + gamemodeName);
        }
        predicates.add(entity -> {
            if (entity instanceof ServerPlayer player) {
                return (player.gameMode.getGameModeForPlayer() == gamemode) != inverse;
            }
            return false;
        });
        this.includesEntities = false;
        return this;
    }

    public EntitySelectorBuilderJS gamemode(String gamemodeName) {
        return gamemode(gamemodeName, false);
    }

    /** Filters by scoreboard team; inverts selection if inverse is true. */
    public EntitySelectorBuilderJS team(String team, boolean inverse) {
        predicates.add(entity -> {
            var entityTeam = entity.getTeam();
            String teamName = entityTeam == null ? "" : entityTeam.getName();
            return teamName.equals(team) != inverse;
        });
        return this;
    }

    public EntitySelectorBuilderJS team(String team) {
        return team(team, false);
    }

    /** Filters by scoreboard tag; empty string matches "no tag"; inverts selection if inverse is true. */
    public EntitySelectorBuilderJS tag(String tag, boolean inverse) {
        predicates.add(entity -> {
            var tags = entity.getTags();
            return (tag.isEmpty() ? tags.isEmpty() : tags.contains(tag)) != inverse;
        });
        return this;
    }

    public EntitySelectorBuilderJS tag(String tag) {
        return tag(tag, false);
    }

    /** Filters by experience level; naturally excludes non-players. */
    public EntitySelectorBuilderJS level(int minLevel, int maxLevel) {
        if (minLevel < 0 || maxLevel < 0) {
            throw new IllegalArgumentException("EntitySelectors.level: level cannot be negative");
        }
        if (minLevel > maxLevel) {
            throw new IllegalArgumentException("EntitySelectors.level: min level cannot be greater than max level");
        }
        predicates.add(entity ->
                entity instanceof Player player
                        && player.experienceLevel >= minLevel
                        && player.experienceLevel <= maxLevel);
        this.includesEntities = false;
        return this;
    }

    /** Maximum number of results (>=1). */
    public EntitySelectorBuilderJS limit(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("EntitySelectors.limit: limit must be at least 1");
        }
        this.maxResults = limit;
        return this;
    }

    /** Order: Arbitrary (default, stops upon finding, fastest). */
    public EntitySelectorBuilderJS orderArbitrary() {
        this.order = EntitySelector.ORDER_ARBITRARY;
        return this;
    }

    /** Order: Nearest first. */
    public EntitySelectorBuilderJS orderNearest() {
        this.order = EntitySelectorParser.ORDER_NEAREST;
        return this;
    }

    /** Order: Furthest first. */
    public EntitySelectorBuilderJS orderFurthest() {
        this.order = EntitySelectorParser.ORDER_FURTHEST;
        return this;
    }

    /** Order: Random. */
    public EntitySelectorBuilderJS orderRandom() {
        this.order = EntitySelectorParser.ORDER_RANDOM;
        return this;
    }

    /**
     * Constructs the {@link EntitySelector}. AABB and distance function semantics mirror
     * {@code EntitySelectorParser#create()}: volume parameters (dx/dy/dz) use ±1 padding
     * AABB; if only a distance maximum is set, a {@code 2d+1} box centered at the anchor is generated.
     */
    public EntitySelector create() {
        AABB aabb;
        if (deltaX == null && deltaY == null && deltaZ == null) {
            Double maxDistance = maxDistanceOrNull(distance);
            aabb = maxDistance == null
                    ? null
                    : new AABB(-maxDistance, -maxDistance, -maxDistance,
                            maxDistance + 1.0, maxDistance + 1.0, maxDistance + 1.0);
        } else {
            aabb = createAabb(
                    deltaX == null ? 0.0 : deltaX,
                    deltaY == null ? 0.0 : deltaY,
                    deltaZ == null ? 0.0 : deltaZ);
        }
        // If x/y/z are not set, the position function is identity (the anchor passed to find is used directly)
        Function<Vec3, Vec3> position;
        if (x != null || y != null || z != null) {
            position = vec3 -> new Vec3(
                    x == null ? vec3.x : x,
                    y == null ? vec3.y : y,
                    z == null ? vec3.z : z);
        } else {
            position = Function.identity();
        }
        return new EntitySelector(
                maxResults,
                includesEntities,
                worldLimited,
                List.copyOf(predicates),
                distance,
                position,
                aabb,
                order,
                false,
                null,
                null,
                type,
                false);
    }

    private static Double maxDistanceOrNull(MinMaxBounds.Doubles range) {
        if (range == null) {
            return null;
        }
        return range.max().orElse(null);
    }

    /** Mirrors {@code EntitySelectorParser#createAabb()}: negative delta extends downwards, positive adds +1 padding. */
    private static AABB createAabb(double d, double e, double f) {
        boolean negX = d < 0.0;
        boolean negY = e < 0.0;
        boolean negZ = f < 0.0;
        double minX = negX ? d : 0.0;
        double minY = negY ? e : 0.0;
        double minZ = negZ ? f : 0.0;
        double maxX = (negX ? 0.0 : d) + 1.0;
        double maxY = (negY ? 0.0 : e) + 1.0;
        double maxZ = (negZ ? 0.0 : f) + 1.0;
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /// Resolves an entity type by ID, defaulting to the `minecraft` namespace.
    private static EntityType<?> entityType(String entityTypeId) {
        String normalized = entityTypeId.indexOf(':') >= 0 ? entityTypeId : "minecraft:" + entityTypeId;
        return BuiltInRegistries.ENTITY_TYPE
                .getOptional(ResourceLocation.parse(normalized))
                .orElseThrow(() -> new IllegalArgumentException("EntitySelectors.type: unknown entity type: " + entityTypeId));
    }

    private static boolean isPlayerType(EntityType<?> resolved) {
        EntityType<?> player = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("minecraft:player"));
        return resolved == player;
    }

    /** All players ({@code @a}). */
    public static EntitySelectorBuilderJS allPlayers() {
        var builder = new EntitySelectorBuilderJS();
        builder.maxResults = Integer.MAX_VALUE;
        builder.includesEntities = false;
        return builder.type("minecraft:player");
    }

    /** All entities (including players, {@code @e}). */
    public static EntitySelectorBuilderJS allEntities() {
        var builder = new EntitySelectorBuilderJS();
        builder.maxResults = Integer.MAX_VALUE;
        builder.includesEntities = true;
        return builder;
    }

    /** Nearest player ({@code @p}, depends on anchor sorting). */
    public static EntitySelectorBuilderJS nearestPlayer() {
        var builder = new EntitySelectorBuilderJS();
        builder.maxResults = 1;
        builder.includesEntities = false;
        return builder.orderNearest().type("minecraft:player");
    }

    /** Nearest entity (including players). */
    public static EntitySelectorBuilderJS nearestEntity() {
        var builder = new EntitySelectorBuilderJS();
        builder.maxResults = 1;
        builder.includesEntities = true;
        return builder.orderNearest();
    }

    /** Random player ({@code @r}). */
    public static EntitySelectorBuilderJS randomPlayer() {
        var builder = new EntitySelectorBuilderJS();
        builder.maxResults = 1;
        builder.includesEntities = false;
        return builder.orderRandom().type("minecraft:player");
    }

    /** Random entity (including players). */
    public static EntitySelectorBuilderJS randomEntity() {
        var builder = new EntitySelectorBuilderJS();
        builder.maxResults = 1;
        builder.includesEntities = true;
        return builder.orderRandom();
    }
}
