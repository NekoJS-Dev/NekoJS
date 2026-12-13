package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.ItemSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ItemSpecTest {

    @Test
    void itemSpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> ItemSpec.class.getMethod("neko$getId"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(ItemSpec.class, new ItemSpec() {});
    }
}
