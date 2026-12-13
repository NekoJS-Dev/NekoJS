package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.probe.ProbeBackendRegistry;

/// Freezing the registry rejects duplicate `(languageId, name)` keys within a
/// bootstrap. A full reload replaces the previous registry with the newly locked one.
public final class ProbeBackendsPoint {

    /** Extension point id. */
    public static final String ID = "nekojs:probe_backends";

    private ProbeBackendsPoint() {
    }

    public interface Contributor extends NekoJSPlugin {

        /// Registers probe backends. Use distinct names for alternatives targeting the same language.
        void registerProbeBackends(ProbeBackendRegistry registry);
    }

    /// The extension point definition, registered from the [NekoBuiltinPointsPlugin] list.
    public static final NekoExtensionPoint<ProbeBackendRegistry> POINT =
            NekoExtensionPoint.builder(ID)
                    .initializer(context -> new ProbeBackendRegistry())
                    .collector(NekoJSPlugin::registerProbeBackends)
                    .finisher(registry -> {
                        registry.lock();
                        ProbeBackendRegistry.setInstance(registry);
                        return registry;
                    })
                    .build();
}
