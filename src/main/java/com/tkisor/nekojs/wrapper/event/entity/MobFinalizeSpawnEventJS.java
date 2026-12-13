//? if >=26 {
package com.tkisor.nekojs.wrapper.event.entity;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.level.ServerLevelAccessor;

/// Carries the mob, level, local difficulty, spawn reason and optional group data for
/// `EntityEvents.finalizeSpawn`. Fabric posts before the intercepted finalization step.
/// Cancelling skips that step, but callers may still add the mob to the level.
@Doc("Fired after a mob's spawn data is finalized (EntityEvents.finalizeSpawn). Dispatched by entity type.")
@Doc("Fabric: notification only — not cancellable, spawn data / difficulty cannot be rewritten.")
@Getter
public class MobFinalizeSpawnEventJS {

    @Doc("The mob being spawned.")
    private final Mob mob;

    @Doc("The spawn level.")
    private final ServerLevelAccessor level;

    @Doc("The difficulty of the spawn position.")
    private final DifficultyInstance difficulty;

    @Doc("The spawn reason (natural / chunk generation / spawner / event ...).")
    private final EntitySpawnReason spawnType;

    @Doc("The spawn group data (may be null for natural spawns).")
    private final SpawnGroupData spawnData;

    public MobFinalizeSpawnEventJS(Mob mob, ServerLevelAccessor level, DifficultyInstance difficulty,
                                   EntitySpawnReason spawnType, SpawnGroupData spawnData) {
        this.mob = mob;
        this.level = level;
        this.difficulty = difficulty;
        this.spawnType = spawnType;
        this.spawnData = spawnData;
    }
}
//?}
