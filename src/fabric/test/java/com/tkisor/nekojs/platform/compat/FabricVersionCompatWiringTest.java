package com.tkisor.nekojs.platform.compat;

import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies that the Fabric test classpath provides a [McVersionCompat.Impl] service.
class FabricVersionCompatWiringTest {

    @Test
    void fabricNodeProvidesVersionCompatImpl() {
        assertTrue(ServiceLoader.load(McVersionCompat.Impl.class, McVersionCompat.class.getClassLoader())
                        .findFirst().isPresent(),
                "no McVersionCompat.Impl provider on this Fabric node's test classpath: "
                        + "expected a version module META-INF/services entry");
    }
}
