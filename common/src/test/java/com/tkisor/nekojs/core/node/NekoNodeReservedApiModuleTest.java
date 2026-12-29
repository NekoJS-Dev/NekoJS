package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.OwnedPlugin;
import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.core.plugin.NekoPluginRuntime;
import com.tkisor.nekojs.core.plugin.ScriptModulesPoint;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.NekoModuleTestFixtures;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoNodeReservedApiModuleTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "nekojs:event", "nekojs:event/stable", "nekojs:event/versioned/namespace-test",
            "nekojs:event/unknown/namespace-test", "nekojs/plugins/namespace-test/api/stable",
            "nekojs/api/stable", "java:java/lang/String"
    })
    void rejectsReservedPrimaryAndAliasBeforePublishingOrExecuting(String route) {
        TestPlatformInit.ensureInitialized();
        NekoModuleTestFixtures.restoreBundledPlugins();
        var previous = NekoPluginRuntime.current();
        for (boolean alias : List.of(false, true)) {
            var plugin = new ReservedModulePlugin(route, alias);
            var owned = new OwnedPlugin(new PluginIdentity("namespace-test",
                    plugin.getClass().getName(), URI.create("test:namespace-test")), plugin);
            var failure = assertThrows(RuntimeException.class,
                    () -> NekoPluginRuntime.bootstrapOwned(List.of(owned), new ScriptPropertyRegistry.Impl()));
            var diagnostic = new StringBuilder();
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) diagnostic.append(cause.getMessage());
            assertTrue(diagnostic.toString().contains("NEKO-4057"), diagnostic::toString);
            assertTrue(diagnostic.toString().contains(route), diagnostic::toString);
            assertSame(previous, NekoPluginRuntime.current());
        }
    }

    private record ReservedModulePlugin(String route, boolean alias) implements ScriptModulesPoint.Contributor {
        @Override
        public void registerScriptModules(ScriptModuleRegistrar registry) {
            var module = ScriptModule.builder(alias ? "example:ok" : route)
                    .source("bad.js", "throw new Error('Unexpected execution');");
            if (alias) module.alias(route);
            registry.register(module.build());
        }
    }
}
