package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.client.renderer.NekoEntityRenderers;
import com.tkisor.nekojs.wrapper.registry.gen.EntityTypeBuilder;
import net.minecraft.client.renderer.entity.EntityRenderers;

/// Registers startup script entity renderers on Fabric 26.1-26.3; overridden in `versions/26.4.0-fabric/`.
final class FabricEntityRendererRegistration {

    private FabricEntityRendererRegistration() {}

    @SuppressWarnings("deprecation")
    static void register() {
        EntityTypeBuilder.registeredEntityTypes().forEach(type ->
                EntityRenderers.register(type, NekoEntityRenderers.provider(EntityTypeBuilder.renderConfiguration(type))));
    }
}
