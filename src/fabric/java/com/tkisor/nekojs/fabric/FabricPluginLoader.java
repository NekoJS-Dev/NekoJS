package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.client.posteffect.NekoPostEffectPlugin;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.probe.NekoProbeBuiltinPlugin;
import com.tkisor.nekojs.probe.MinecraftTypeDocsPlugin;
import com.tkisor.nekojs.util.selector.EntitySelectorsPlugin;
import com.tkisor.nekojs.villager.VillagerTradesPlugin;
import com.tkisor.nekojs.wrapper.registry.gen.NekoRegistryPointsPlugin;
import net.fabricmc.loader.api.FabricLoader;

import java.util.List;

/// Fabric requires an explicit list of built-in plugins. Third-party plugins declare
/// a `nekojs` entrypoint in `fabric.mod.json`.
public final class FabricPluginLoader {
    private FabricPluginLoader() {}

    /// Bootstrap constructs `NekoBuiltinPointsPlugin` with arguments, so it is not listed here.
    private static final List<Class<?>> BUILTIN_PLUGINS = List.of(
            NekoCommonBuiltinPlugin.class,
            NekoProbeBuiltinPlugin.class,
            MinecraftTypeDocsPlugin.class,
            PythonTranspilerPlugin.class,
            NekoRegistryPointsPlugin.class,
            EntitySelectorsPlugin.class,
            VillagerTradesPlugin.class,
            NekoPostEffectPlugin.class,
            FabricCorePlugin.class);

    public static void loadPlugins() {
        for (Class<?> plugin : BUILTIN_PLUGINS) {
            NekoJSBasePluginManager.registerClass("nekojs", plugin);
        }
        for (var container : FabricLoader.getInstance().getEntrypointContainers("nekojs", NekoJSPlugin.class)) {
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
    }
}
