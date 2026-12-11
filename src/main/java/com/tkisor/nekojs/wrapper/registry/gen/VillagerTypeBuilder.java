package com.tkisor.nekojs.wrapper.registry.gen;

import net.minecraft.resources.Identifier;
//? if >=26 {
import net.minecraft.world.entity.npc.villager.VillagerType;
//?} else {
/*import net.minecraft.world.entity.npc.VillagerType;
*///?}

/**
 * Builder for villager types. A villager type is a pure marker with no configuration fields, and
 * its identity comes from the registration id. Textures come from
 * {@code assets/<ns>/textures/entity/villager/<type>/...}, and a data map sets the
 * biome-to-type mapping, which is not this builder's job.
 */
public class VillagerTypeBuilder extends RegistryObjectBuilder<VillagerType> {

    public VillagerTypeBuilder(Identifier id) {
        super(id);
    }

    @Override
    public VillagerType build() {
        //? if >=26 {
        return new VillagerType();
        //?} else {
        /*return new VillagerType(id.getPath());
        *///?}
    }
}
