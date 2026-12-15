package com.tkisor.nekojs.wrapper.event.entity;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/// Fabric exposes captured death drops as mutable item stacks after stage filtering.
/// Returning `true` cancels the entire selection, including script additions. Otherwise
/// added stacks pass through loot filtering before spawning. NeoForge exposes native
/// item entities instead.
@Doc("Fired when a living entity's death drops are generated (EntityEvents.drops). Dispatched by entity type.")
@Doc("Cancellable on fabric: return true to skip vanilla death drops (script-provided event.drops are then spawned).")
@Getter
public class LivingDropsEventJS {

    @Doc("The dying entity.")
    private final LivingEntity entity;

    @Doc("The damage source of the death.")
    private final DamageSource source;

    /// A mutable copy of the supplied stack list.
    @Doc("The drops. Empty when fired on fabric (vanilla generates them internally); push items here and cancel the event to spawn them instead.")
    private final List<ItemStack> drops;

    public LivingDropsEventJS(LivingEntity entity, DamageSource source, List<ItemStack> drops) {
        this.entity = entity;
        this.source = source;
        this.drops = new ArrayList<>(drops);
    }
}
