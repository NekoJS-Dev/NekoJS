package com.tkisor.nekojs.wrapper.pdata;

import com.tkisor.nekojs.api.inject.EntityExtension;
import com.tkisor.nekojs.api.inject.EntityPDataStore;
import com.tkisor.nekojs.network.PDataDeltaPacket;
import com.tkisor.nekojs.network.PDataSyncPacket;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/// Server-thread baselines are shared by an entity's trackers. Its owner has a separate view.
/// Tracking starts with a full packet. Changes replace whole top-level values, never merge lists.
public final class PDataSyncService {
    private static final int MAX_SYNCS_PER_TICK = 256;
    private static final Map<Integer, Entity> DIRTY_ENTITIES = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final Map<Integer, State> STATES = new HashMap<>();
    private static final Map<Integer, Integer> SERVER_REVISIONS = new HashMap<>();
    private static final Map<Integer, CompoundTag> CLIENT_ENTITY_MIRROR = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> CLIENT_REVISIONS = new ConcurrentHashMap<>();
    private static long tick;

    private static final class State {
        CompoundTag trackers;
        CompoundTag owner;
        long nextTick;
    }

    private PDataSyncService() {}

    public static void markDirty(Entity entity) {
        if (!entity.level().isClientSide()) DIRTY_ENTITIES.put(entity.getId(), entity);
    }

    // Entity equality compares numeric IDs. An old instance must not dequeue its replacement.
    private static boolean dequeue(Entity entity) {
        synchronized (DIRTY_ENTITIES) {
            if (DIRTY_ENTITIES.get(entity.getId()) != entity) return false;
            DIRTY_ENTITIES.remove(entity.getId());
            return true;
        }
    }

    /// Joining, changing dimensions or changing visibility must bypass ordinary throttling.
    public static void refresh(Entity entity) {
        runOnServer(entity, () -> {
            int id = entity.getId();
            STATES.remove(id);
            // A fresh player with no data needs no initial clear. Do not dequeue an explicit
            // script write that is already waiting for the next flush.
            if (SERVER_REVISIONS.containsKey(id) || !data(entity).isEmpty()) markDirty(entity);
        });
    }

    static void setVisibility(Entity entity, String key, String mode) {
        if ("owner".equals(mode) && !(entity instanceof ServerPlayer)) {
            throw new IllegalArgumentException("[NEKO-5369] Owner visibility requires player PData");
        }
        var policy = PDataSyncPolicy.load(entity);
        var before = policy.rules().copy();
        policy.visibility(key, mode);
        if (!before.equals(policy.rules())) {
            policy.save(entity);
            refresh(entity);
        }
    }

    static void setSyncInterval(Entity entity, int ticks) {
        var policy = PDataSyncPolicy.load(entity);
        if (ticks == policy.interval()) return;
        policy.interval(ticks);
        policy.save(entity);
        runOnServer(entity, () -> {
            State state = STATES.get(entity.getId());
            if (state != null) state.nextTick = tick;
        });
    }

    public static void syncNow(Entity entity) {
        runOnServer(entity, () -> {
            dequeue(entity);
            STATES.remove(entity.getId());
            send(entity);
        });
    }

    public static void syncTo(Entity entity, ServerPlayer player) {
        runOnServer(entity, () -> {
            int id = entity.getId();
            boolean self = entity == player;
            var visible = PDataSyncPolicy.load(entity).visible(data(entity), self);
            var full = trackingSnapshot(id, visible);
            if (full == null) return;
            PlayPacketDispatchers.get().sendToPlayer(player, full);
            // A watcher can join partway through a throttled batch. The next flush must cover
            // even changes reverted between this snapshot and that flush.
            State state = STATES.get(id);
            if (state != null && !full.data().equals(self ? state.owner : state.trackers)) {
                if (self) state.owner = null;
                else state.trackers = null;
            }
        });
    }

    public static void clearFor(Entity entity, ServerPlayer player) {
        runOnServer(entity, () -> {
            var clear = clearSnapshot(entity.getId());
            if (clear != null) PlayPacketDispatchers.get().sendToPlayer(player, clear);
        });
    }

    private static CompoundTag data(Entity entity) {
        return EntityPDataStore.getPDataTag(entity, EntityExtension.NEKO_PDATA_KEY);
    }

    public static void copyPlayerData(Entity original, Entity replacement) {
        runOnServer(replacement, () -> {
            PDataSyncPolicy.load(original).save(replacement);
            EntityPDataStore.setPDataTag(replacement, EntityExtension.NEKO_PDATA_KEY, data(original));
            refresh(replacement);
        });
    }

    private static void runOnServer(Entity entity, Runnable action) {
        if (entity.level().isClientSide()) return;
        MinecraftServer server = entity.level().getServer();
        if (server != null && !server.isSameThread()) server.execute(action);
        else action.run();
    }

    public static void flush(MinecraftServer server) {
        if (server != null && !server.isSameThread()) {
            server.execute(() -> flush(server));
            return;
        }
        tick++;
        if (DIRTY_ENTITIES.isEmpty()) return;
        int sent = 0;
        for (Entity entity : DIRTY_ENTITIES.values().toArray(Entity[]::new)) {
            if (sent >= MAX_SYNCS_PER_TICK) break;
            if (entity.isRemoved() || entity.level().isClientSide()) {
                dequeue(entity);
                continue;
            }
            State state = STATES.get(entity.getId());
            if (state != null && tick < state.nextTick) continue;
            if (!dequeue(entity)) continue;
            send(entity);
            sent++;
        }
    }

    private static void send(Entity entity) {
        int id = entity.getId();
        State state = STATES.computeIfAbsent(id, ignored -> new State());
        var policy = PDataSyncPolicy.load(entity);
        CompoundTag data = data(entity);
        state.trackers = publish(entity, false, state.trackers, policy.visible(data, false));
        if (entity instanceof ServerPlayer) {
            state.owner = publish(entity, true, state.owner, policy.visible(data, true));
        }
        state.nextTick = tick + policy.interval();
    }

    private static CompoundTag publish(Entity entity, boolean self, CompoundTag previous, CompoundTag visible) {
        int id = entity.getId();
        var update = PDataUpdate.prepare(id, SERVER_REVISIONS.getOrDefault(id, 0) + 1, previous, visible);
        if (update == null) return previous;
        SERVER_REVISIONS.put(id, update.full().revision());
        PlayPacketDispatchers.get().sendPData(entity, self, update.payload(), update.full());
        return update.full().data();
    }

    // Tracking and removal also run for entities that never shared any data. Only a
    // previously published ID can have a stale mirror or a delayed packet to invalidate.
    static PDataSyncPacket trackingSnapshot(int id, CompoundTag visible) {
        if (visible.isEmpty()) return clearSnapshot(id);
        int revision = SERVER_REVISIONS.merge(id, 1, Integer::sum);
        return PDataUpdate.prepare(id, revision, null, visible).full();
    }

    static PDataSyncPacket clearSnapshot(int id) {
        Integer revision = SERVER_REVISIONS.computeIfPresent(id, (key, old) -> old + 1);
        return revision == null ? null : new PDataSyncPacket(id, revision, new CompoundTag());
    }

    public static void onEntityRemoved(Entity entity) {
        runOnServer(entity, () -> {
            dequeue(entity);
            STATES.remove(entity.getId());
            var clear = clearSnapshot(entity.getId());
            if (clear != null) PlayPacketDispatchers.get().sendToPlayersTrackingEntityAndSelf(entity, clear);
        });
    }

    public static CompoundTag clientMirror(Entity entity) {
        return clientMirrorById(entity.getId());
    }

    public static CompoundTag clientMirrorById(int entityId) {
        CompoundTag data = CLIENT_ENTITY_MIRROR.get(entityId);
        return data == null ? new CompoundTag() : data.copy();
    }

    public static boolean hasPendingClientData(int entityId) {
        return CLIENT_ENTITY_MIRROR.containsKey(entityId);
    }

    public static void acceptClientSync(PDataSyncPacket packet) {
        if (packet.revision() < CLIENT_REVISIONS.getOrDefault(packet.entityId(), -1)) return;
        CLIENT_REVISIONS.put(packet.entityId(), packet.revision());
        if (packet.data().isEmpty()) CLIENT_ENTITY_MIRROR.remove(packet.entityId());
        else CLIENT_ENTITY_MIRROR.put(packet.entityId(), packet.data().copy());
    }

    public static void acceptClientDelta(PDataDeltaPacket packet) {
        int id = packet.entityId();
        if (packet.revision() <= CLIENT_REVISIONS.getOrDefault(id, -1)) return;
        CompoundTag base = CLIENT_ENTITY_MIRROR.get(id);
        if (base == null) return;
        CompoundTag next = base.copy();
        for (String key : PersistentDataJS.keys(packet.removed())) next.remove(key);
        for (String key : PersistentDataJS.keys(packet.changed())) next.put(key, packet.changed().get(key).copy());
        CLIENT_REVISIONS.put(id, packet.revision());
        CLIENT_ENTITY_MIRROR.put(id, next);
    }

    public static void resetServerState() {
        DIRTY_ENTITIES.clear();
        STATES.clear();
        SERVER_REVISIONS.clear();
        tick = 0;
    }

    public static void clearClientMirrors() {
        CLIENT_ENTITY_MIRROR.clear();
        CLIENT_REVISIONS.clear();
    }
}
