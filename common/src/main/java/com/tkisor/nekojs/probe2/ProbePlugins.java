package com.tkisor.nekojs.probe2;

import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;

/// helper class for operating on [ProbePlugin]s
@RegisterNekoJSPlugin
public class ProbePlugins implements NekoExtensionProvider {

    public static final NekoExtensionPoint<List<ProbePlugin>> EXTENSION_POINT = NekoExtensionPoint
        .builder("nekojs:probe_plugins", ProbePlugin.class)
        .initializer(cx -> new ArrayList<ProbePlugin>())
        .collector((p, l) -> l.add(p))
        .finisher(List::copyOf)
        .build();

    private static NekoExtensionHandle<List<ProbePlugin>> HANDLE;

    @Override
    public void registerPluginExtensionPoints(NekoExtensionRegistry registry) {
        HANDLE = registry.register(EXTENSION_POINT);
    }

    public static <T> void forEach(T target, BiConsumer<ProbePlugin, T> action) {
        Objects.requireNonNull(action, "action == null");
        Objects.requireNonNull(HANDLE, "Probe plugins not collected");

        for (var plugin : HANDLE.result()) {
            try {
                action.accept(plugin, target);
            } catch (Exception e) {
                // TODO: error logging
            }
        }
    }
}
