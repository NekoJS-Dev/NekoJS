package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.PlayerSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerSpecTest {

    @Test
    void playerSpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$isOp"));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$give", Object.class));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$setGamemode", String.class));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$getGamemode"));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$addXpLevels", int.class));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$addXpPoints", int.class));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$getXpLevel"));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$setXpLevel", int.class));
        assertDoesNotThrow(() -> PlayerSpec.class.getMethod("neko$kick", Object.class));
    }

    @Test
    void ambiguousMethodsExcludedFromSpec() {
        // neko$addXp(int) is removed from the spec because its meaning is ambiguous: NF adds levels, CR adds points
        assertThrows(NoSuchMethodException.class,
            () -> PlayerSpec.class.getMethod("neko$addXp", int.class));
        // isCreative and sendMessage do not enter the spec: they collide with native zero-argument methods
        assertThrows(NoSuchMethodException.class,
            () -> PlayerSpec.class.getMethod("neko$isCreative"));
        assertThrows(NoSuchMethodException.class,
            () -> PlayerSpec.class.getMethod("neko$sendMessage", Object.class));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(PlayerSpec.class, new PlayerSpec() {});
    }
}
