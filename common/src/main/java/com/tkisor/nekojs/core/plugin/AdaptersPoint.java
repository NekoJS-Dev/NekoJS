package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;

import java.util.List;

/// The built-in `nekojs:adapters` extension point; a self-contained Point file (ADR-0001).
/// Collects a list of type adapters using [JSTypeAdapterRegistry.Impl] as its accumulator,
/// freezing and validating alias chains when the point finishes.
public final class AdaptersPoint {

    /// The extension point id; part of the observable contract.
    public static final String ID = "nekojs:adapters";

    private AdaptersPoint() {
    }

    /// Explicit declaration form, collected the same way as overriding the matching NekoJSPlugin
    /// hook: the plugin is collected by the `nekojs:adapters` extension point.
    public interface Contributor extends NekoJSPlugin {

        /// Registers JS-to-Java type adapters, so parameters such as `string -> ItemStack` convert
        /// automatically. The adapters also drive generation of the probe input aliases
        /// (`$ItemStack_`).
        default void registerAdapters(JSTypeAdapterRegistry registry) {
        }
    }

    /// The extension point definition, registered by the [NekoBuiltinPointsPlugin] manifest.
    public static final NekoExtensionPoint<List<JSTypeAdapter<?>>> POINT =
            NekoExtensionPoint.builder(ID)
                    .initializer(context -> new JSTypeAdapterRegistry.Impl())
                    .collector(NekoJSPlugin::registerAdapters)
                    .finisher(registry -> {
                        registry.freeze();
                        return List.copyOf(registry.view());
                    })
                    .build();
}
