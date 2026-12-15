package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FabricBuiltinPluginDiscoveryTest {
    private static final String PYTHON = "com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin";

    @Test
    void discoversCommonAndGamePluginsWithoutBootstrapOrNeoForgeClasses() {
        var names = FabricPluginInventory.builtins().stream().map(Class::getName).toList();
        assertEquals(names.size(), new HashSet<>(names).size(), "Duplicate built-in discovery");
        for (String expected : List.of(
                NekoCommonBuiltinPlugin.class.getName(),
                "com.tkisor.nekojs.probe.NekoProbeBuiltinPlugin",
                "com.tkisor.nekojs.probe.MinecraftTypeDocsPlugin",
                PYTHON,
                "com.tkisor.nekojs.wrapper.registry.gen.NekoRegistryPointsPlugin",
                "com.tkisor.nekojs.util.selector.EntitySelectorsPlugin",
                "com.tkisor.nekojs.villager.VillagerTradesPlugin",
                "com.tkisor.nekojs.client.posteffect.NekoPostEffectPlugin",
                "com.tkisor.nekojs.fabric.FabricCorePlugin")) {
            assertTrue(names.contains(expected), () -> "Missing built-in plugin: " + expected);
        }
        assertFalse(names.contains("com.tkisor.nekojs.core.plugin.NekoBuiltinPointsPlugin"));
        assertFalse(names.contains("com.tkisor.nekojs.core.NekoJSCorePlugin"));
    }

    @Test
    void annotatedCompilersRegisterTheSameFrontendsFromTheCommonRoot() throws Exception {
        var registry = ScriptCompilerRegistry.createRuntimeRegistry();
        for (Class<?> type : FabricPluginInventory.builtins()) {
            if (type == NekoCommonBuiltinPlugin.class || type.getName().equals(PYTHON)) {
                type.asSubclass(NekoJSPlugin.class).getDeclaredConstructor().newInstance()
                        .registerScriptCompilers(registry);
            }
        }
        registry.freeze();
        assertEquals("nekojs:typescript", registry.capture(".ts").frontend().id());
        assertEquals("nekojs:python", registry.capture(".py").frontend().id());
    }

    /// The fixture supplies the discovery roots without a Python implementation.
    @Test
    void bundledDiscoveryDoesNotRequirePython(@TempDir Path directory) throws Exception {
        Path jar = directory.resolve("nekojs-without-python.jar");
        var bundled = Set.of(FabricPluginLoader.class, RegisterNekoJSPlugin.class, NekoCommonBuiltinPlugin.class);
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (Class<?> type : bundled) {
                String path = type.getName().replace('.', '/') + ".class";
                out.putNextEntry(new JarEntry(path));
                try (var in = type.getResourceAsStream("/" + path)) {
                    if (in == null) throw new IOException("Missing class resource: " + path);
                    in.transferTo(out);
                }
                out.closeEntry();
            }
        }

        var parent = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("com.tkisor.nekojs.core.compiler.python.")
                        || bundled.stream().anyMatch(type -> type.getName().equals(name))) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        };
        try (var loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, parent)) {
            assertThrows(ClassNotFoundException.class, () -> loader.loadClass(PYTHON));
            var discover = loader.loadClass(FabricPluginLoader.class.getName()).getDeclaredMethod("builtinPlugins");
            discover.setAccessible(true);
            assertEquals(List.of(loader.loadClass(NekoCommonBuiltinPlugin.class.getName())), discover.invoke(null));
        }
    }
}
