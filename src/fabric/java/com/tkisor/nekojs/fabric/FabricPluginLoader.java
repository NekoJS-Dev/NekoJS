package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;

import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/// Discovers annotated plugins in NekoJS and mods that declare a positive NekoJS dependency.
/// Existing Fabric entrypoints supply their own instances, including custom language adapters.
public final class FabricPluginLoader {
    private static final ClassLoader CLASSES = FabricPluginLoader.class.getClassLoader();
    private static final String BUILTIN_PACKAGE = "com/tkisor/nekojs";

    private FabricPluginLoader() {}

    public static void loadPlugins() {
        for (Class<?> plugin : builtinPlugins()) {
            NekoJSBasePluginManager.registerClass(NekoJS.MODID, plugin);
        }
        var loader = FabricLoader.getInstance();
        loadAddons(loader.getEntrypointContainers(NekoJS.MODID, NekoJSPlugin.class), loader.getAllMods(), CLASSES);
    }

    static void loadAddons(Iterable<EntrypointContainer<NekoJSPlugin>> entrypoints,
                           Iterable<ModContainer> mods, ClassLoader classes) {
        for (var container : entrypoints) {
            String modId = container.getProvider().getMetadata().getId();
            try {
                NekoJSPlugin plugin = container.getEntrypoint();
                if (plugin == null) {
                    NekoJS.LOGGER.error("NekoJS plugin entrypoint for mod '{}' returned null", modId);
                    continue;
                }
                NekoJSBasePluginManager.registerPlugin(modId, plugin);
            } catch (RuntimeException | LinkageError e) {
                NekoJS.LOGGER.error("Failed to load NekoJS plugin entrypoint for mod '{}'", modId, e);
            }
        }

        for (var mod : mods) {
            var metadata = mod.getMetadata();
            String owner = metadata.getId();
            if (NekoJS.MODID.equals(owner) || metadata.getDependencies().stream().noneMatch(dependency ->
                    dependency.getKind().isPositive() && NekoJS.MODID.equals(dependency.getModId()))) {
                continue;
            }
            for (Path root : mod.getRootPaths()) {
                for (Class<?> plugin : annotatedPlugins(root, root, classes)) {
                    NekoJSBasePluginManager.registerClass(owner, plugin);
                }
            }
        }
    }

    /// Development runs may load common and Fabric classes from different roots.
    static List<Class<?>> builtinPlugins() {
        Set<Path> locations = new LinkedHashSet<>();
        locations.add(codeSource(FabricPluginLoader.class));
        locations.add(codeSource(RegisterNekoJSPlugin.class));
        List<Class<?>> plugins = new ArrayList<>();
        for (Path location : locations) {
            if (Files.isDirectory(location)) {
                plugins.addAll(annotatedPlugins(location, location.resolve(BUILTIN_PACKAGE), CLASSES));
            } else {
                try (var jar = FileSystems.newFileSystem(location)) {
                    plugins.addAll(annotatedPlugins(jar.getPath("/"), jar.getPath("/", BUILTIN_PACKAGE), CLASSES));
                } catch (IOException e) {
                    throw new IllegalStateException("Cannot read NekoJS plugin archive " + location, e);
                }
            }
        }
        return plugins;
    }

    private static Path codeSource(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Invalid plugin code source for " + type.getName(), e);
        }
    }

    /// A shared class loader can resolve the same binary name from another mod.
    private static boolean owns(Path root, Class<?> plugin) throws IOException {
        URI uri = root.toUri();
        if ("jar".equals(uri.getScheme())) {
            String archive = uri.getRawSchemeSpecificPart();
            if (!archive.endsWith("!/")) return false;
            root = Path.of(URI.create(archive.substring(0, archive.length() - 2)));
        }
        return Files.isSameFile(codeSource(plugin), root);
    }

    private static List<Class<?>> annotatedPlugins(Path root, Path directory, ClassLoader classes) {
        List<Class<?>> plugins = new ArrayList<>();
        ClassFile reader = ClassFile.of();
        try (var files = Files.find(directory, Integer.MAX_VALUE, (path, attributes) ->
                attributes.isRegularFile() && path.toString().endsWith(".class"))) {
            files.forEach(path -> {
                if (root.relativize(path).startsWith("META-INF")) return;
                try {
                    var model = reader.parse(path);
                    var annotations = model.findAttribute(Attributes.runtimeVisibleAnnotations());
                    if (annotations.isEmpty() || annotations.get().annotations().stream().noneMatch(annotation ->
                            annotation.className().equalsString(RegisterNekoJSPlugin.class.descriptorString()))) {
                        return;
                    }
                    String name = model.thisClass().asInternalName();
                    if (!root.resolve(name + ".class").equals(path)) return;
                    Class<?> plugin = Class.forName(name.replace('/', '.'), false, classes);
                    if (owns(root, plugin) && plugin.isAnnotationPresent(RegisterNekoJSPlugin.class)) {
                        plugins.add(plugin);
                    }
                } catch (IOException | ClassNotFoundException | RuntimeException | LinkageError e) {
                    NekoJS.LOGGER.warn("Could not inspect NekoJS plugin candidate {}", path, e);
                }
            });
        } catch (IOException | RuntimeException e) {
            NekoJS.LOGGER.warn("Could not scan NekoJS plugins in {}", directory, e);
        }
        return plugins;
    }
}
