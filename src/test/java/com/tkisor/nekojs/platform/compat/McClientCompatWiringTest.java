package com.tkisor.nekojs.platform.compat;

import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Wiring regression for the client compat layer: shared code obtains the per-node compat
/// implementation through `ServiceLoader`. When the services file is missing, the first call throws
/// `IllegalStateException` at runtime. This test verifies directly on the test classpath that every
/// node (NeoForge 1.21.1/26.1.2/26.2.0 and Fabric 26.1.2/26.2.0) provides its own provider without
/// initializing Minecraft classes.
class McClientCompatWiringTest {

    @Test
    void versionModuleProvidesClientCompatImpl() {
        assertTrue(ServiceLoader.load(McClientCompat.Impl.class, McClientCompat.class.getClassLoader())
                        .findFirst().isPresent(),
                "no McClientCompat.Impl provider on this platform's test classpath: "
                        + "expected META-INF/services entry from the version module");
        assertNull(McClientCompat.get().mainRenderTarget(null),
                "mainRenderTarget(null) must safely return null on every node");
    }
}
