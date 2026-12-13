package com.tkisor.nekojs.fabric.event;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.StableEntityEvent;
import com.tkisor.nekojs.bindings.event.EntityEvents;
import com.tkisor.nekojs.bindings.event.ServerLevelEventThread;
import com.tkisor.nekojs.wrapper.event.entity.EntityLeaveLevelEventJS;
import com.tkisor.nekojs.wrapper.event.entity.EntityTickEventJS;
import com.tkisor.nekojs.wrapper.event.entity.LivingDropsEventJS;
import com.tkisor.nekojs.wrapper.event.entity.MobFinalizeSpawnEventJS;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ServerLevelAccessor;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.ArrayList;

/// Routes Fabric entity callbacks to {@link EntityEvents}. Mixins supply drops, spawn,
/// tick and item-use events. {@link #ensureRegistered()} connects `leaveLevel` to the
/// server's entity unload callback.
public final class FabricEntityEventBindingsV2 {

    private static final AtomicBoolean UNLOAD_REGISTERED = new AtomicBoolean(false);
    private static final ThreadLocal<PassengerTickDelivery> PASSENGER_TICK_DELIVERY = new ThreadLocal<>();

    private FabricEntityEventBindingsV2() {}

    /// Registers the unload callback once during entity event setup. Repeated calls do nothing.
    public static void ensureRegistered() {
        if (!UNLOAD_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) ->
                EntityEvents.LEAVE_LEVEL.post(new EntityLeaveLevelEventJS(entity, level), entity.getType()));
    }

    public static boolean isStableLeave(EntityLeaveLevelEventJS event) {
        return event instanceof StableTrackingEnd;
    }

    public static void postTrackingEnd(Entity entity, ServerLevel level) {
        if (level.getServer().isSameThread() && EntityEvents.LEAVE_LEVEL.hasStableModuleListeners(ScriptType.SERVER)) {
            EntityEvents.LEAVE_LEVEL.postStableModuleNotification(
                    new StableTrackingEnd(entity, level), entity.getType(), ScriptType.SERVER);
        }
    }

    private static final class StableTrackingEnd extends EntityLeaveLevelEventJS {
        private StableTrackingEnd(Entity entity, ServerLevel level) {
            super(entity, level);
        }
    }

    /// Offers captured death drops to script listeners before spawning them.
    ///
    /// @return the selected stacks, or `null` if a listener cancelled the drops
    public static List<ItemStack> collectDrops(LivingEntity entity, DamageSource source, List<ItemEntity> drops) {
        List<ItemStack> stacks = drops.stream().map(ItemEntity::getItem).toList();
        if (!EntityEvents.DROPS.hasListeners()) return new ArrayList<>(stacks);
        var payload = new LivingDropsEventJS(entity, source, stacks);
        return EntityEvents.DROPS.post(payload, entity.getType()) ? null : payload.getDrops();
    }

    private static final ThreadLocal<Mob> ACTIVE_FINALIZE_SPAWN = new ThreadLocal<>();

    public static SpawnGroupData wrapFinalizeSpawn(Mob mob, ServerLevelAccessor level, DifficultyInstance difficulty,
                                                   EntitySpawnReason reason, SpawnGroupData data,
                                                   Operation<SpawnGroupData> original) {
        Mob previous = ACTIVE_FINALIZE_SPAWN.get();
        ACTIVE_FINALIZE_SPAWN.set(mob);
        try {
            if (postFinalizeSpawn(mob, level, difficulty, reason, data)) {
                return null;
            }
            return original.call(mob, level, difficulty, reason, data);
        } finally {
            if (previous == null) {
                ACTIVE_FINALIZE_SPAWN.remove();
            } else {
                ACTIVE_FINALIZE_SPAWN.set(previous);
            }
        }
    }

    public static boolean postFallbackFinalizeSpawn(Mob mob, ServerLevelAccessor level, DifficultyInstance difficulty,
                                                    EntitySpawnReason reason, SpawnGroupData data) {
        return ACTIVE_FINALIZE_SPAWN.get() != mob && postFinalizeSpawn(mob, level, difficulty, reason, data);
    }

    /// Posts the spawn event before vanilla finalization so listeners can cancel it.
    private static boolean postFinalizeSpawn(Mob mob, ServerLevelAccessor level, DifficultyInstance difficulty,
                                            EntitySpawnReason spawnType, SpawnGroupData spawnData) {
        if (!EntityEvents.FINALIZE_SPAWN.hasListeners()) {
            return false;
        }
        return EntityEvents.FINALIZE_SPAWN.post(
                new MobFinalizeSpawnEventJS(mob, level, difficulty, spawnType, spawnData),
                mob.getType());
    }

    /// Runs before a non-passenger entity ticks on the server.
    public static void postTickPre(Entity entity) {
        if (!EntityEvents.TICK_PRE.hasListeners()) {
            return;
        }
        EntityEvents.TICK_PRE.post(new EntityTickEventJS(entity, entity.level()), entity.getType());
    }

    /// Runs after a non-passenger entity ticks on the server.
    public static void postTickPost(Entity entity) {
        if (!EntityEvents.TICK_POST.hasListeners()) {
            return;
        }
        EntityEvents.TICK_POST.post(new EntityTickEventJS(entity, entity.level()), entity.getType());
    }

    public static void wrapVersionedPassengerTick(Entity entity, Operation<Void> original) {
        wrapPassengerTick(entity, original, false);
    }

    public static void wrapStablePassengerTick(Entity entity, Operation<Void> original) {
        if (entity.level().isClientSide()) {
            original.call(entity);
            return;
        }
        wrapPassengerTick(entity, original, true);
    }

    public static boolean includesVersionedTick(EntityTickEventJS event) {
        PassengerTickDelivery delivery = PASSENGER_TICK_DELIVERY.get();
        return delivery == null || delivery.event() != event || !delivery.stable();
    }

    public static boolean includesStableTick(EntityTickEventJS event) {
        if (!ServerLevelEventThread.isCurrent(event.getLevel())) return false;
        PassengerTickDelivery delivery = PASSENGER_TICK_DELIVERY.get();
        return delivery == null || delivery.event() != event || delivery.stable();
    }

    private static void wrapPassengerTick(Entity entity, Operation<Void> original, boolean stable) {
        postPassengerTick(EntityEvents.TICK_PRE, entity, stable);
        original.call(entity);
        postPassengerTick(EntityEvents.TICK_POST, entity, stable);
    }

    private static void postPassengerTick(EventBusJS<EntityTickEventJS, EntityType<?>> bus, Entity entity,
                                          boolean stable) {
        if (!bus.hasListeners()) {
            return;
        }
        var event = new EntityTickEventJS(entity, entity.level());
        PassengerTickDelivery previous = PASSENGER_TICK_DELIVERY.get();
        PASSENGER_TICK_DELIVERY.set(new PassengerTickDelivery(event, stable));
        try {
            if (stable) {
                bus.postStableModuleNotification(event, entity.getType(), ScriptType.SERVER);
            } else {
                bus.post(event, entity.getType());
            }
        } finally {
            if (previous == null) {
                PASSENGER_TICK_DELIVERY.remove();
            } else {
                PASSENGER_TICK_DELIVERY.set(previous);
            }
        }
    }

    private record PassengerTickDelivery(EntityTickEventJS event, boolean stable) {}

    /// Checks item use before the server writes the active stack.
    ///
    /// @return `true` if a listener cancelled starting item use
    public static boolean postUseItemStarted(LivingEntity entity, ItemStack stack, int duration) {
        if (!EntityEvents.USE_START.hasListeners() || stack.isEmpty()
                || !ServerLevelEventThread.isCurrent(entity.level())) {
            return false;
        }
        StableEntityEvent payload = FabricStableEventProjections.entityEvent(entity, duration);
        return EntityEvents.USE_START.post(payload, stack.getItem());
    }

    /// Checks early release before the server invokes the stack's release action.
    ///
    /// @return `true` if a listener cancelled releasing the item
    public static boolean postUseItemStopped(LivingEntity entity, ItemStack stack, int remainingTicks) {
        if (!EntityEvents.USE_STOP.hasListeners() || stack.isEmpty()
                || !ServerLevelEventThread.isCurrent(entity.level())) {
            return false;
        }
        StableEntityEvent payload = FabricStableEventProjections.entityEvent(entity, remainingTicks);
        return EntityEvents.USE_STOP.post(payload, stack.getItem());
    }

    /// Reports completed server-side use with the stack and remaining ticks captured before completion.
    public static void postUseItemFinished(LivingEntity entity, ItemStack stack, int remainingTicks) {
        if (!EntityEvents.USE_FINISHED.hasListeners() || stack.isEmpty()
                || !ServerLevelEventThread.isCurrent(entity.level())) {
            return;
        }
        StableEntityEvent payload = FabricStableEventProjections.entityEvent(entity, remainingTicks);
        EntityEvents.USE_FINISHED.post(payload, stack.getItem());
    }

    /// Checks whether item use should continue at the start of a server update.
    ///
    /// @return `true` if a listener cancelled continued use
    public static boolean postUseItemTick(LivingEntity entity, ItemStack stack, int remainingTicks) {
        if (!EntityEvents.USE_TICK.hasListeners() || stack.isEmpty()
                || !ServerLevelEventThread.isCurrent(entity.level())) {
            return false;
        }
        StableEntityEvent payload = FabricStableEventProjections.entityEvent(entity, remainingTicks);
        return EntityEvents.USE_TICK.post(payload, stack.getItem());
    }
}
