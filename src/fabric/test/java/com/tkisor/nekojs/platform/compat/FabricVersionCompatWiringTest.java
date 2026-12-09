package com.tkisor.nekojs.platform.compat;

import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that [McVersionCompat] is wired on every Fabric node: the node jar and test classpath
/// must provide a `META-INF/services` entry for [McVersionCompat.Impl].
///
/// `LevelExtension.neko$spawnLightning`, injected by `inject.MixinLevel` in the shared tree,
/// resolves the lightning entity type through this facade. Without a provider that call fails
/// during the [ServiceLoader] step of [McVersionCompat] initialization, while the generated `.d.ts`
/// already advertises `spawnLightning`. This test does not trigger Minecraft class initialization,
/// because instantiating the provider resolves the method body lazily.
class FabricVersionCompatWiringTest {

    @Test
    void fabricNodeProvidesVersionCompatImpl() {
        assertTrue(ServiceLoader.load(McVersionCompat.Impl.class, McVersionCompat.class.getClassLoader())
                        .findFirst().isPresent(),
                "no McVersionCompat.Impl provider on this Fabric node's test classpath: "
                        + "expected a version module META-INF/services entry");
    }
}
