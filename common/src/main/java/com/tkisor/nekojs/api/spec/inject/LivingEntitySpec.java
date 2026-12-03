package com.tkisor.nekojs.api.spec.inject;

import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.spec.PlatformAvailability;

/// Cross-platform extension interface for `LivingEntity`, required on every loader and Minecraft
/// version.
///
/// Each platform's `LivingEntityExtension` must `extends LivingEntitySpec` and provide a
/// platform-specific `default` implementation of every `neko$` method. The `default` bodies in this
/// interface throw [UnsupportedOperationException], so a method a platform extension fails to
/// override reports a clear error at runtime.
///
/// **Excluded to avoid collisions:** these methods are **not** in this spec because they collide
/// with a no-arg method of the same name on the native `LivingEntity` / `EntityLivingBase`, and
/// Graal cannot dispatch them:
/// - `getHealth()` / `setHealth(float)` / `getMaxHealth()` / `heal(float)` — platforms have a
///   native method of the same name with the same behavior, so JS uses the native one.
/// - `getMainHandItem()` — modern Minecraft has a native no-arg method of the same name (Cleanroom
///   does not collide, but cross-platform consistency requires excluding it).
///
/// **Parameter and return types:** equipment getters return `Object` (the platform's native
/// `ItemStack`), and potion effects are addressed by string id. The spec names no concrete MC type,
/// which keeps `common` free of Minecraft classes.
@RemapByPrefix("neko$")
@PlatformAvailability
public interface LivingEntitySpec {

    /** Deals damage to this entity from a generic damage source. */
    default void neko$damage(float amount) {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$damage not implemented");
    }

    /** Returns the item in the off hand. */
    default Object neko$getOffHandItem() {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$getOffHandItem not implemented");
    }

    /** Returns the head equipment item. */
    default Object neko$getHeadItem() {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$getHeadItem not implemented");
    }

    /** Returns the chest equipment item. */
    default Object neko$getChestItem() {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$getChestItem not implemented");
    }

    /** Returns the legs equipment item. */
    default Object neko$getLegsItem() {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$getLegsItem not implemented");
    }

    /** Returns the feet equipment item. */
    default Object neko$getFeetItem() {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$getFeetItem not implemented");
    }

    /**
     * Adds a potion effect by string id.
     *
     * @param effectId       potion id, such as {@code "minecraft:speed"} or {@code "speed"}
     * @param duration       duration in ticks
     * @param amplifier      amplifier (0 = level I)
     * @return {@code true} if the effect exists and was added
     */
    default boolean neko$addEffect(String effectId, int duration, int amplifier) {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$addEffect not implemented");
    }

    /**
     * Removes a potion effect by string id.
     *
     * @param effectId potion id
     * @return {@code true} if the effect exists and was removed
     */
    default boolean neko$removeEffect(String effectId) {
        throw new UnsupportedOperationException("LivingEntitySpec.neko$removeEffect not implemented");
    }
}
