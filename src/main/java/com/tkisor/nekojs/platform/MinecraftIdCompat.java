package com.tkisor.nekojs.platform;

import com.tkisor.nekojs.api.data.NekoId;
import net.minecraft.resources.Identifier;

/// Shared Minecraft implementation of [NekoIdCompat.Adapter] for both NeoForge and Fabric.
/// Stonecutter's `!mc_ids` replacement maps `Identifier` to `ResourceLocation` on 1.21.1.
public final class MinecraftIdCompat implements NekoIdCompat.Adapter {
    @Override
    public Class<?> platformIdType() { return Identifier.class; }

    @Override
    public NekoId fromPlatformId(Object id) {
        if (!(id instanceof Identifier nativeId)) {
            throw new IllegalArgumentException("[NEKO-4056] Expected a native resource ID");
        }
        return NekoId.resource(nativeId.getNamespace(), nativeId.getPath());
    }

    @Override
    public Identifier toPlatformId(NekoId id) {
        return Identifier.fromNamespaceAndPath(id.namespace(), id.path());
    }
}
