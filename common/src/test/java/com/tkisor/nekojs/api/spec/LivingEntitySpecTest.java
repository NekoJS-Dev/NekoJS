package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.LivingEntitySpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LivingEntitySpecTest {

    @Test
    void livingEntitySpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$damage", float.class));
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$getOffHandItem"));
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$getHeadItem"));
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$getChestItem"));
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$getLegsItem"));
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$getFeetItem"));
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$addEffect", String.class, int.class, int.class));
        assertDoesNotThrow(() -> LivingEntitySpec.class.getMethod("neko$removeEffect", String.class));
    }

    @Test
    void ambiguousMethodsExcludedFromSpec() {
        // getHealth, setHealth, getMaxHealth, heal and getMainHandItem are not in the spec: they collide with
        // native methods of the same name on both platforms
        assertThrows(NoSuchMethodException.class,
            () -> LivingEntitySpec.class.getMethod("neko$getHealth"));
        assertThrows(NoSuchMethodException.class,
            () -> LivingEntitySpec.class.getMethod("neko$setHealth", float.class));
        assertThrows(NoSuchMethodException.class,
            () -> LivingEntitySpec.class.getMethod("neko$getMaxHealth"));
        assertThrows(NoSuchMethodException.class,
            () -> LivingEntitySpec.class.getMethod("neko$heal", float.class));
        assertThrows(NoSuchMethodException.class,
            () -> LivingEntitySpec.class.getMethod("neko$getMainHandItem"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(LivingEntitySpec.class, new LivingEntitySpec() {});
    }
}
