package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.api.stage.gate.RegionShape;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.RegionGate;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/// Tracks per-player last-safe coordinates and enforces spatial region entry gates by rejecting
/// disallowed movement or teleporting trapped players to the nearest safe exit.
final class StageRegionGuard {

    private record LastSafePos(NekoId dimensionId, double x, double y, double z) {
    }

    private final Map<UUID, LastSafePos> lastSafePositions = new ConcurrentHashMap<>();

    void clear() {
        this.lastSafePositions.clear();
    }

    void remove(UUID playerUuid) {
        this.lastSafePositions.remove(playerUuid);
    }

    void recordInitialSafePosition(
            ServerPlayer player,
            CompiledStageGateSnapshot snapshot,
            StageReadView playerView,
            StageReadView serverView
    ) {
        NekoId dimId = MinecraftStageRegistryAccess.dimensionId(player.level());
        if (dimId != null && snapshot.canEnterRegion(
                dimId,
                player.getX(),
                player.getY(),
                player.getZ(),
                playerView,
                serverView
        )) {
            this.lastSafePositions.put(
                    player.getUUID(),
                    new LastSafePos(dimId, player.getX(), player.getY(), player.getZ())
            );
        }
    }

    boolean rejectRegionMovement(
            ServerPlayer player,
            double x,
            double y,
            double z,
            NekoId dimension,
            CompiledStageGateSnapshot currentSnapshot,
            StageReadView playerView,
            StageReadView serverView
    ) {
        double currentX = player.getX();
        double currentY = player.getY();
        double currentZ = player.getZ();
        RegionGate currentRule = currentSnapshot.deniedRegionRule(
                dimension, currentX, currentY, currentZ, playerView, serverView, RegionGate::allowEnter);
        boolean currentAllowed = currentRule == null;
        if (currentAllowed && player.onGround()) {
            this.lastSafePositions.put(player.getUUID(), new LastSafePos(dimension, currentX, currentY, currentZ));
        }
        boolean samePosition = x == currentX && y == currentY && z == currentZ;
        RegionGate locked = samePosition
                ? currentRule
                : currentSnapshot.deniedRegionRule(
                        dimension, x, y, z, playerView, serverView, RegionGate::allowEnter);
        if (locked == null) {
            return false;
        }
        StageFeedbackThrottler.notifyLockedRule(player, locked, "region_enter:" + dimension);
        if (currentAllowed) {
            if (!player.isPassenger() && !samePosition) {
                player.connection.teleport(currentX, currentY, currentZ, player.getYRot(), player.getXRot());
            }
            return true;
        }
        LastSafePos safe = this.lastSafePositions.get(player.getUUID());
        if (!isSafeRegionPosition(player, dimension, safe, currentSnapshot, playerView, serverView)) {
            safe = findRegionExit(player, dimension, currentRule, currentSnapshot, playerView, serverView);
        }
        if (safe != null) {
            player.stopRiding();
            player.connection.teleport(safe.x(), safe.y(), safe.z(), player.getYRot(), player.getXRot());
            this.lastSafePositions.put(player.getUUID(), safe);
        }
        return true;
    }

    private static boolean isSafeRegionPosition(
            ServerPlayer player,
            NekoId dimension,
            @Nullable LastSafePos point,
            CompiledStageGateSnapshot snapshot,
            StageReadView playerView,
            StageReadView serverView
    ) {
        if (point == null || !dimension.equals(point.dimensionId()) || !snapshot.canEnterRegion(
                dimension, point.x(), point.y(), point.z(), playerView, serverView)) {
            return false;
        }
        var pos = BlockPos.containing(point.x(), point.y(), point.z());
        var level = player.level();
        return level.hasChunkAt(pos) && level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.noCollision(player, player.getBoundingBox().move(
                        point.x() - player.getX(), point.y() - player.getY(), point.z() - player.getZ()))
                && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    private static @Nullable LastSafePos findRegionExit(
            ServerPlayer player,
            NekoId dimension,
            @Nullable RegionGate gate,
            CompiledStageGateSnapshot snapshot,
            StageReadView playerView,
            StageReadView serverView
    ) {
        if (gate == null) {
            return null;
        }
        LastSafePos nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        for (RegionShape shape : gate.shapes()) {
            if (!shape.contains(dimension, x, y, z)) {
                continue;
            }
            double[][] exits = {
                    {shape.minX() - 1.5, z},
                    {shape.maxX() + 1.5, z},
                    {x, shape.minZ() - 1.5},
                    {x, shape.maxZ() + 1.5}
            };
            for (double[] exit : exits) {
                for (int offset = -4; offset <= 4; offset++) {
                    LastSafePos point = new LastSafePos(dimension, exit[0], Math.floor(y) + offset, exit[1]);
                    double distance = player.distanceToSqr(point.x(), point.y(), point.z());
                    if (distance < nearestDistance
                            && isSafeRegionPosition(player, dimension, point, snapshot, playerView, serverView)) {
                        nearest = point;
                        nearestDistance = distance;
                    }
                }
            }
        }
        return nearest;
    }
}
