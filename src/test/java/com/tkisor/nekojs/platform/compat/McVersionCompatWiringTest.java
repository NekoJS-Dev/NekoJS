// TODO(fabric): the fabric side has no matching implementation yet; remove this whole-file guard
// once the port is done
//? if neoforge {
//? if >=26 {
package com.tkisor.nekojs.platform.compat;

import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that the NeoForge 26.x classpath supplies a [McVersionCompat.Impl] via [ServiceLoader].
class McVersionCompatWiringTest {

    @Test
    void versionModuleProvidesVersionCompatImpl() {
        assertTrue(ServiceLoader.load(McVersionCompat.Impl.class, McVersionCompat.class.getClassLoader())
                        .findFirst().isPresent(),
                "no McVersionCompat.Impl provider on this 26.x platform's test classpath: "
                        + "expected META-INF/services entry from neoforge-26.x");
    }
}
//?}
//?}
