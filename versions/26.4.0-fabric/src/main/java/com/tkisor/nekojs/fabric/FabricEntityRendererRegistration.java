package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.client.renderer.NekoEntityRenderers;
import com.tkisor.nekojs.wrapper.registry.gen.EntityTypeBuilder;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.renderer.entity.EntityRenderers;

/// Registers startup script entity renderers on Fabric 26.4 via [BuiltInClientRegistries#ENTITY_RENDERER].
final class FabricEntityRendererRegistration {

    private FabricEntityRendererRegistration() {}

    static void register() {
        EntityTypeBuilder.registeredEntityTypes().forEach(type ->
                EntityRenderers.register(
                        BuiltInClientRegistries.ENTITY_RENDERER,
                        type,
                        NekoEntityRenderers.provider(EntityTypeBuilder.renderConfiguration(type))));
    }
}
