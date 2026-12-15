package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.LevelSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LevelSpecTest {

    @Test
    void levelSpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$getBlockState", int.class, int.class, int.class));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$getId"));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$setBlock", int.class, int.class, int.class, Object.class));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$getTime"));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$setTime", long.class));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$getPlayers"));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$isRaining"));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$setRaining", boolean.class));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$isDay"));
        assertDoesNotThrow(() -> LevelSpec.class.getMethod("neko$data"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(LevelSpec.class, new LevelSpec() {});
    }
}
