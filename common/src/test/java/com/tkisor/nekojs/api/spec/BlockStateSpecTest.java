package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.BlockStateSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockStateSpecTest {

    @Test
    void blockStateSpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> BlockStateSpec.class.getMethod("neko$hasTag", String.class));
        assertDoesNotThrow(() -> BlockStateSpec.class.getMethod("neko$is", String.class));
        assertDoesNotThrow(() -> BlockStateSpec.class.getMethod("neko$getId"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(BlockStateSpec.class, new BlockStateSpec() {});
    }
}
