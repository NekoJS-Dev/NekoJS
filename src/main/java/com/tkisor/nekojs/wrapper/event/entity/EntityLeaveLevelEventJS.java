package com.tkisor.nekojs.wrapper.event.entity;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/// Non-cancellable `EntityEvents.leaveLevel` notification when a server stops tracking
/// an entity, including removal after death, dimension changes and chunk unloads.
@Doc("Fired when an entity is unloaded / removed from a ServerLevel (EntityEvents.leaveLevel). Dispatched by entity type.")
@Doc("Not cancellable. Server-side instances only.")
@Getter
public class EntityLeaveLevelEventJS {

    @Doc("The entity leaving the level.")
    private final Entity entity;

    @Doc("The level the entity is leaving.")
    private final Level level;

    public EntityLeaveLevelEventJS(Entity entity, Level level) {
        this.entity = entity;
        this.level = level;
    }
}
