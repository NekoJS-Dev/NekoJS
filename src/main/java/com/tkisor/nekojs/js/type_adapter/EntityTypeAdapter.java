package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.data.AbstractJSTypeAdapter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;

/// Accepts an entity type or resolves its registry ID from a string, `NekoId`
/// or `Identifier`. An unqualified string uses the `minecraft` namespace.
public class EntityTypeAdapter extends SimpleRegistryBasedAdapter<EntityType<?>> {

    @SuppressWarnings("unchecked")
    public EntityTypeAdapter() {
        super(BuiltInRegistries.ENTITY_TYPE, (Class<EntityType<?>>) (Class<?>) EntityType.class, "EntityType");
    }
}
