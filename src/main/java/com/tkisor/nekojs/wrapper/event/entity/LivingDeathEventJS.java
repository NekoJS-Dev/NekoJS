package com.tkisor.nekojs.wrapper.event.entity;

import lombok.Getter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/// Exposes the dying living entity as `event.entity` and the damage source as `event.source`.
public class LivingDeathEventJS {

    @Getter
    private final LivingEntity entity;

    @Getter
    private final DamageSource source;

    public LivingDeathEventJS(LivingEntity entity, DamageSource source) {
        this.entity = entity;
        this.source = source;
    }
}
