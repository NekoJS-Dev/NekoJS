package com.tkisor.nekojs.wrapper.event.level;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;

/// Server-side [Explosion] payload. Cancelling `LevelEvents.explosionStart` or its
/// deprecated alias `beforeExplosion` prevents the explosion. `explosionDetonate` and
/// its deprecated alias `afterExplosion` are notifications only.
/// This payload does not expose lists of affected blocks or entities.
@Doc("Fired around an explosion (LevelEvents.explosionStart / explosionDetonate).")
@Getter
public class LevelExplosionEventJS extends LevelEventJS {

    @Doc("The explosion object (26.x vanilla Explosion interface; level, center, radius, source entity).")
    private final Explosion explosion;

    public LevelExplosionEventJS(ServerLevel level, Explosion explosion) {
        super(level);
        this.explosion = explosion;
    }

    @Doc("Explosion center position.")
    public Vec3 getCenter() {
        return explosion.center();
    }

    @Doc("Explosion radius.")
    public float getRadius() {
        return explosion.radius();
    }

    @Doc("The explosion's direct source entity (may be null).")
    public Entity getSourceEntity() {
        return explosion.getDirectSourceEntity();
    }

    @Doc("The player who caused the explosion, or null if not a player-source explosion.")
    public Player getPlayer() {
        if (getSourceEntity() instanceof Player player) return player;
        return getIndirectSourceEntity() instanceof Player owner ? owner : null;
    }

    @Doc("The entity the explosion damage is attributed to for credit/knockback (may be null).")
    public Entity getIndirectSourceEntity() {
        return explosion.getIndirectSourceEntity();
    }
}
