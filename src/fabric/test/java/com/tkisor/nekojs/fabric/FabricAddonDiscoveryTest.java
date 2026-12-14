package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.integration.jei.RecipeViewerEventsPlugin;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.fabricmc.loader.api.metadata.ModDependency;
import net.fabricmc.loader.api.metadata.ModMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FabricAddonDiscoveryTest {
    private static final String MAIN = "com.example.addon.ExampleAddonPlugin";
    private static final String SECONDARY = "com.example.addon.ExampleAddonSecondaryPlugin";
    private final Map<Field, Object> originals = new LinkedHashMap<>();

    @BeforeEach
    void isolateManager() throws ReflectiveOperationException {
        replace(NekoJSBasePluginManager.class, "ENTRIES", new CopyOnWriteArrayList<>());
        replace(NekoJSBasePluginManager.class, "sortedView", null);
        replace(NekoJSBasePluginManager.class, "ownedView", null);
        replace(Platform.class, "INSTANCE", platform(false, Set.of()));
    }

    private void replace(Class<?> type, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        originals.put(field, field.get(null));
        field.set(null, value);
    }

    @AfterEach
    void restoreManager() throws IllegalAccessException {
        for (var entry : originals.entrySet()) entry.getKey().set(null, entry.getValue());
    }

    @Test
    void annotationAndEntrypointShareOneOwnerAndInstance(@TempDir Path temp) throws Exception {
        Path jar = Path.of(System.getProperty("nekojs.test.externalAddonJar"));
        Path shadow = Files.copy(jar, temp.resolve("shadow.jar"));
        try (var archive = FileSystems.newFileSystem(jar);
             var duplicate = FileSystems.newFileSystem(shadow);
             var classes = new URLClassLoader(new URL[]{jar.toUri().toURL()}, getClass().getClassLoader())) {
            ModContainer addon = mod("exampleaddon", ModDependency.Kind.DEPENDS, archive.getPath("/"));
            NekoJSPlugin main = (NekoJSPlugin) classes.loadClass(MAIN).getConstructor().newInstance();
            FabricPluginLoader.loadAddons(List.of(entrypoint(addon, main)), List.of(
                    mod("shadow", ModDependency.Kind.DEPENDS, duplicate.getPath("/")), addon), classes);
            var entries = NekoJSBasePluginManager.getOwnedPlugins();
            assertEquals(List.of(MAIN, SECONDARY), entries.stream().map(p -> p.plugin().getClass().getName()).toList());
            assertTrue(entries.stream().allMatch(p -> p.identity().ownerId().equals("exampleaddon")));
            assertSame(main, entries.getFirst().plugin());
        }
    }

    @Test
    void discoversExplodedAddonWithoutEntrypointAndSkipsNegativeDependencies(@TempDir Path root) throws Exception {
        String name = SECONDARY.replace('.', '/') + ".class";
        Path jar = Path.of(System.getProperty("nekojs.test.externalAddonJar"));
        try (var archive = FileSystems.newFileSystem(jar);
             var classes = new URLClassLoader(new URL[]{root.toUri().toURL()}, getClass().getClassLoader())) {
            Files.createDirectories(root.resolve(name).getParent());
            Files.copy(archive.getPath("/", name), root.resolve(name));
            String contributor = "com/example/addon/GreetingContributor.class";
            Files.copy(archive.getPath("/", contributor), root.resolve(contributor));
            FabricPluginLoader.loadAddons(List.of(), List.of(
                    mod("breaks", ModDependency.Kind.BREAKS, root),
                    mod("conflicts", ModDependency.Kind.CONFLICTS, root),
                    mod("optional", ModDependency.Kind.SUGGESTS, root)), classes);
            var entries = NekoJSBasePluginManager.getOwnedPlugins();
            assertEquals(List.of("optional"), entries.stream().map(p -> p.identity().ownerId()).toList());
            assertEquals(SECONDARY, entries.getFirst().plugin().getClass().getName());
        }
    }

    @Test
    void unrelatedModIsNotScannedButItsExplicitEntrypointStillWorks() {
        var metadata = stub(ModMetadata.class, Map.of("getId", "legacy", "getDependencies", List.of()));
        ModContainer owner = stub(ModContainer.class, Map.of("getMetadata", metadata));
        NekoJSPlugin plugin = new NekoJSPlugin() {};
        FabricPluginLoader.loadAddons(List.of(entrypoint(owner, plugin)), List.of(owner), getClass().getClassLoader());
        var entries = NekoJSBasePluginManager.getOwnedPlugins();
        assertEquals(1, entries.size());
        assertEquals("legacy", entries.getFirst().identity().ownerId());
        assertSame(plugin, entries.getFirst().plugin());
    }

    @Test
    void viewerPluginRequiresItsNeoForgeEventProducerAndJeiClient() throws Exception {
        Field singleton = Platform.class.getDeclaredField("INSTANCE");
        singleton.setAccessible(true);
        for (var host : List.of(platform(true, Set.of("fabricloader", "jei")),
                platform(true, Set.of("neoforge")), platform(false, Set.of("neoforge", "jei")))) {
            singleton.set(null, host);
            NekoJSBasePluginManager.registerClass("nekojs", RecipeViewerEventsPlugin.class);
            assertTrue(NekoJSBasePluginManager.getPlugins().isEmpty());
        }
        singleton.set(null, platform(true, Set.of("neoforge", "jei")));
        NekoJSBasePluginManager.registerClass("nekojs", RecipeViewerEventsPlugin.class);
        assertEquals(List.of(RecipeViewerEventsPlugin.class),
                NekoJSBasePluginManager.getPlugins().stream().map(Object::getClass).toList());
    }

    private static EntrypointContainer<NekoJSPlugin> entrypoint(ModContainer owner, NekoJSPlugin plugin) {
        return new EntrypointContainer<>() {
            @Override public ModContainer getProvider() { return owner; }
            @Override public NekoJSPlugin getEntrypoint() { return plugin; }
        };
    }

    private static ModContainer mod(String owner, ModDependency.Kind kind, Path root) {
        var dependency = stub(ModDependency.class, Map.of("getKind", kind, "getModId", "nekojs"));
        var metadata = stub(ModMetadata.class, Map.of("getId", owner, "getDependencies", List.of(dependency)));
        return stub(ModContainer.class, Map.of("getMetadata", metadata, "getRootPaths", List.of(root)));
    }

    private static IPlatform platform(boolean client, Set<String> mods) {
        return (IPlatform) Proxy.newProxyInstance(IPlatform.class.getClassLoader(), new Class<?>[]{IPlatform.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isClient" -> client;
                    case "isLoaded" -> mods.contains(args[0]);
                    default -> throw new AssertionError(method);
                });
    }

    private static <T> T stub(Class<T> type, Map<String, ?> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (!answers.containsKey(method.getName())) throw new AssertionError(method);
                    return answers.get(method.getName());
                }));
    }
}
