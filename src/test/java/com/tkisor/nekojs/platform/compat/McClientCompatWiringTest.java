package com.tkisor.nekojs.platform.compat;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Wiring regression for the client compat layer: shared code obtains the per-node compat
/// implementation through [CompatServiceLoader]. When the services file is missing or duplicated,
/// the first call throws [IllegalStateException] at runtime. This test verifies directly on the
/// test classpath that every node (NeoForge 1.21.1/26.1.2–26.4.0 and Fabric 26.1.2–26.4.0) provides
/// a unique provider without initializing Minecraft classes.
class McClientCompatWiringTest {

    @Test
    void versionModuleProvidesUniqueClientCompatImpl() {
        long count = ServiceLoader.load(McClientCompat.Impl.class, McClientCompat.class.getClassLoader())
                .stream()
                .count();
        assertEquals(1L, count,
                "expected exactly one McClientCompat.Impl provider on this platform's test classpath "
                        + "from the version module META-INF/services entry");
        assertNull(McClientCompat.get().mainRenderTarget(null),
                "mainRenderTarget(null) must safely return null on every node");
    }

    @Test
    void compatServiceLoaderEnforcesStrictUniqueness() {
        IllegalStateException missing = assertThrows(IllegalStateException.class,
                () -> CompatServiceLoader.selectUnique(CharSequence.class, List.of(), "test provider"));
        assertTrue(missing.getMessage().contains(CharSequence.class.getName()),
                "missing-provider message must name the service type");

        String single = "only-provider";
        CharSequence resolved = CompatServiceLoader.selectUnique(
                CharSequence.class,
                List.of(provider(String.class, single)),
                "test provider");
        assertSame(single, resolved);

        IllegalStateException conflict = assertThrows(IllegalStateException.class,
                () -> CompatServiceLoader.selectUnique(
                        CharSequence.class,
                        List.of(provider(String.class, "first"), provider(StringBuilder.class, new StringBuilder())),
                        "test provider"));
        assertTrue(conflict.getMessage().contains(String.class.getName()),
                "conflict message must list the first conflicting provider class");
        assertTrue(conflict.getMessage().contains(StringBuilder.class.getName()),
                "conflict message must list the second conflicting provider class");
    }

    private static <T, P extends T> ServiceLoader.Provider<T> provider(Class<P> type, P instance) {
        return new ServiceLoader.Provider<>() {
            @Override
            public Class<? extends T> type() {
                return type;
            }

            @Override
            public T get() {
                return instance;
            }
        };
    }
}
