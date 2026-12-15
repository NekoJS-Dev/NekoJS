package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.BlockSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockSpecTest {

    @Test
    void blockSpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> BlockSpec.class.getMethod("neko$getId"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(BlockSpec.class, new BlockSpec() {});
    }
}
