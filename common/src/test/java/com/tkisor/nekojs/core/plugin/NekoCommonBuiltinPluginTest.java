package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The common plugin alone registers built-in languages, script properties and module declarations.
class NekoCommonBuiltinPluginTest {

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void resetProbeBackendRegistry() throws Exception {
        Field inst = ProbeBackendRegistry.class.getDeclaredField("INSTANCE");
        inst.setAccessible(true);
        inst.set(null, null);
    }

    @Test
    void commonBuiltinRegistersLanguagesPropertiesAndModuleContracts() {
        ScriptPropertyRegistry.Impl scriptProps = new ScriptPropertyRegistry.Impl();
        NekoPluginRuntime runtime = NekoPluginBootstrap.bootstrap(
                List.of(new NekoCommonBuiltinPlugin()), scriptProps);

        var registry = runtime.scriptCompilers();
        for (String language : List.of("typescript", "jsx", "tsx")) {
            String extension = language.equals("typescript") ? ".ts" : "." + language;
            var capture = registry.capture(extension);
            assertEquals(language, capture.language().id());
            assertEquals("nekojs:" + language, capture.frontend().id());
        }

        for (ScriptProperty<?> prop : List.of(ScriptProperty.AFTER, ScriptProperty.MODLOADED,
                ScriptProperty.DISABLE, ScriptProperty.PRIORITY)) {
            assertTrue(scriptProps.view().containsKey(prop.name),
                    "script property " + prop.name + " must be registered");
        }

        var path = runtime.scriptModules().stream().filter(module -> module.id().equals("node:path"))
                .findFirst().orElseThrow();
        assertEquals(List.of("node:path", "path"), path.specifiers());
        assertEquals("nekojs:typescript", path.frontend());
        assertTrue(path.api().values().stream().anyMatch(value -> value.name().equals("join")));
        assertTrue(runtime.manualDeclarations().stream()
                .noneMatch(d -> d.declaration() != null && d.declaration().contains("declare module")));
    }
}
