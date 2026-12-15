package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.ItemStackSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ItemStackSpecTest {

    @Test
    void itemStackSpecDeclaresAllUnifiedMethods() {
        assertDoesNotThrow(() -> ItemStackSpec.class.getMethod("neko$getId"));
        assertDoesNotThrow(() -> ItemStackSpec.class.getMethod("neko$withCount", int.class));
        assertDoesNotThrow(() -> ItemStackSpec.class.getMethod("neko$hasEnchantment", String.class, int.class));
        assertDoesNotThrow(() -> ItemStackSpec.class.getMethod("neko$isUnbreakable"));
        assertDoesNotThrow(() -> ItemStackSpec.class.getMethod("neko$setUnbreakable", boolean.class));
        assertDoesNotThrow(() -> ItemStackSpec.class.getMethod("neko$matches", Object.class));
    }

    @Test
    void ambiguousMethodsExcludedFromSpec() {
        // Vanilla already provides these methods, so the spec must not create a facade with the same name.
        assertThrows(NoSuchMethodException.class,
            () -> ItemStackSpec.class.getMethod("neko$copy"));
        assertThrows(NoSuchMethodException.class,
            () -> ItemStackSpec.class.getMethod("neko$getItem"));
        assertThrows(NoSuchMethodException.class,
            () -> ItemStackSpec.class.getMethod("neko$setCount", int.class));
        assertThrows(NoSuchMethodException.class,
            () -> ItemStackSpec.class.getMethod("neko$enchant", String.class, int.class));
        assertThrows(NoSuchMethodException.class,
            () -> ItemStackSpec.class.getMethod("neko$isEnchanted"));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(ItemStackSpec.class, new ItemStackSpec() {});
    }
}
