package com.tkisor.nekojs.wrapper.event.entity;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/// Non-cancellable server payload for `EntityEvents.tickPre` and `tickPost`.
/// Fabric wraps the server's tick calls, so overrides need not call `super.tick()`.
/// For passengers, versioned events surround `rideTick()` and stable events surround
/// the `tick()` call within it.
@Doc("Fired before / after each entity's tick (EntityEvents.tickPre / tickPost). Dispatched by entity type.")
@Doc("Not cancellable. Server-side instances only. High-frequency: use carefully.")
@Getter
public class EntityTickEventJS {

    @Doc("The ticking entity.")
    private final Entity entity;

    @Doc("The level the entity is in.")
    private final Level level;

    public EntityTickEventJS(Entity entity, Level level) {
        this.entity = entity;
        this.level = level;
    }
}
