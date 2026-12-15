package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.EntitySpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EntitySpecTest {

    @Test
    void entitySpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> EntitySpec.class.getMethod("neko$getLevel"));
        assertDoesNotThrow(() -> EntitySpec.class.getMethod("neko$kill"));
        assertDoesNotThrow(() -> EntitySpec.class.getMethod("neko$teleport", double.class, double.class, double.class));
        assertDoesNotThrow(() -> EntitySpec.class.getMethod("neko$remove"));
    }

    @Test
    void ambiguousMethodsExcludedFromSpec() {
        // getId, getX, getY and getZ are not in the spec: they collide with native zero-argument methods on NF,
        // and Graal cannot dispatch them
        assertThrows(NoSuchMethodException.class,
            () -> EntitySpec.class.getMethod("neko$getId"));
        assertThrows(NoSuchMethodException.class,
            () -> EntitySpec.class.getMethod("neko$getX"));
        assertThrows(NoSuchMethodException.class,
            () -> EntitySpec.class.getMethod("neko$getY"));
        assertThrows(NoSuchMethodException.class,
            () -> EntitySpec.class.getMethod("neko$getZ"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(EntitySpec.class, new EntitySpec() {});
    }
}
