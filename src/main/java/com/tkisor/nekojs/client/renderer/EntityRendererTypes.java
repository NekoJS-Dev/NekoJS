package com.tkisor.nekojs.client.renderer;

import com.google.common.reflect.TypeToken;
import net.minecraft.client.renderer.entity.EntityRenderer;

import java.lang.reflect.ParameterizedType;

/** Checks a native renderer's entity generic before installing its erased callback. */
final class EntityRendererTypes {
    private EntityRendererTypes() {}

    static void requireCompatible(Class<?> renderer, Class<?> entityClass) {
        TypeToken<?> accepted = TypeToken.of(renderer).resolveType(EntityRenderer.class.getTypeParameters()[0]);
        if (entityClass == null
                || !(accepted.getType() instanceof Class<?> || accepted.getType() instanceof ParameterizedType)
                || !accepted.isSupertypeOf(entityClass)) {
            throw new IllegalArgumentException("[NEKO-4025] Entity renderer " + renderer.getName()
                    + " is incompatible with " + (entityClass == null ? "an untyped factory" : entityClass.getName()));
        }
    }
}
