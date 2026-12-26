package com.tkisor.nekojs.wrapper.event.entity;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/// Payload for `EntityEvents.damagePre` and `damagePost` with the entity, source and amount.
///
/// NeoForge passes through its native event. Cancelling Pre calls `setNewDamage(0)`
/// and the native damage chain can still dispatch Post. On Fabric the mixin in
/// `actuallyHurt` uses the amount returned by `FabricEntityEventBindings`. Cancelling
/// replaces that amount with zero and Post depends on whether damage was applied.
@Doc("Fired when a living entity is about to take / just took damage (EntityEvents.damagePre / damagePost).")
@Doc("damagePre is cancellable (return true to negate the damage; on NeoForge the damage becomes 0 and damagePost still fires); damagePost is not cancellable.")
@Getter
public class LivingDamageEventJS {

    @Doc("The entity being damaged.")
    private final LivingEntity entity;

    @Doc("The damage source (vanilla DamageSource object).")
    private final DamageSource source;

    @Doc("The damage amount before mitigation.")
    private final float amount;

    public LivingDamageEventJS(LivingEntity entity, DamageSource source, float amount) {
        this.entity = entity;
        this.source = source;
        this.amount = amount;
    }
}
