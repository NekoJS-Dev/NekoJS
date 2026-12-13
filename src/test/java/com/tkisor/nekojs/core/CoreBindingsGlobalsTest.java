//? if neoforge {
package com.tkisor.nekojs.core;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.BindingRegistry;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks that the expected global names are registered for `SERVER` scripts.
class CoreBindingsGlobalsTest {

    @Test
    void wrapperParityGlobalsAreRegistered() {
        BindingRegistry.BindingRegistryImpl registry = new BindingRegistry.BindingRegistryImpl(ScriptType.SERVER).scopedTo("nekojs");

        new NekoJSCorePlugin().registerBinding(registry);

        for (String name : List.of("KMath", "JavaMath", "TextIcons", "DamageSource", "ParticleOptions", "DataMap")) {
            assertTrue(registry.viewRegistered().containsKey(name), "'" + name + "' 应注册为脚本全局");
        }
    }

    @Test
    void parityGlobalsDoNotShadowExistingNames() {
        BindingRegistry.BindingRegistryImpl registry = new BindingRegistry.BindingRegistryImpl(ScriptType.SERVER).scopedTo("nekojs");

        new NekoJSCorePlugin().registerBinding(registry);

        Set<String> names = registry.viewRegistered().keySet();
        // Managed facade globals are registered outside registerBinding.
        for (String existing : List.of("Item", "Block", "Utils", "Color", "Direction")) {
            assertTrue(names.contains(existing), "'" + existing + "' 是既有全局，不应被 parity 工作破坏");
        }
    }
}
//?}
