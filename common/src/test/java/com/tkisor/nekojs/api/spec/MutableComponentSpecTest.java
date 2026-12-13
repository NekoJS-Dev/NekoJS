package com.tkisor.nekojs.api.spec;

import com.tkisor.nekojs.api.spec.inject.MutableComponentSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MutableComponentSpecTest {

    @Test
    void mutableComponentSpecDeclaresAllUnifiedMethods() {
        // --- colors (16, zero-arg) ---
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$black"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$darkBlue"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$darkGreen"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$darkAqua"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$darkRed"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$darkPurple"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$gold"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$gray"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$darkGray"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$blue"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$green"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$aqua"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$red"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$lightPurple"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$yellow"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$white"));

        // --- color helpers ---
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$noColor"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$hasStyle"));

        // --- styles (overloaded pairs: zero-arg + Boolean) ---
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$bold"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$bold", Boolean.class));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$italic"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$italic", Boolean.class));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$underlined"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$underlined", Boolean.class));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$strikethrough"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$strikethrough", Boolean.class));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$obfuscated"));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$obfuscated", Boolean.class));

        // --- other ---
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$insertion", String.class));
        assertDoesNotThrow(() -> MutableComponentSpec.class.getMethod("neko$font", String.class));
    }

    @Test
    void allMethodsAreDefaultWithSentinel() {
        SpecAssertions.assertDefaultSentinels(MutableComponentSpec.class, new MutableComponentSpec() {});
    }
}
