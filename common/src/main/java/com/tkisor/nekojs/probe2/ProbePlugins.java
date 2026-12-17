package com.tkisor.nekojs.probe2;

import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.probe2.ir.gen.IrGen;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformer;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapterOverride;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/// The single place where [ProbePlugin]s are read.
///
/// The extension point is evaluated once per lifecycle, which is the one exception to the
/// instance-based rule in [com.tkisor.nekojs.probe2.ir]. [#irGenerator] is the boundary: it reads
/// the plugins once, copies what they contribute into a fresh [IrGen], and nothing downstream ever
/// touches a static field again. That keeps a generation run self-contained and free of state left
/// over from a previous one.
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

    /// The collected plugins, frozen.
    ///
    /// @throws IllegalStateException when the extension point has not been evaluated yet
    public static List<ProbePlugin> snapshot() {
        NekoExtensionHandle<List<ProbePlugin>> handle = HANDLE;
        if (handle == null) {
            throw new IllegalStateException("Probe plugins have not been collected yet");
        }
        return List.copyOf(handle.result());
    }

    /// Creates a generator carrying every plugin's type overrides and transformers, in registration
    /// order.
    ///
    /// The returned generator holds its own copy of both lists, so collecting plugins again — or a
    /// plugin failing later in the run — cannot change a generation already in progress.
    public static IrGen irGenerator() {
        List<TypeAdapterOverride> overrides = new ArrayList<>();
        List<IrTransformer> transformers = new ArrayList<>();
        for (ProbePlugin plugin : snapshot()) {
            Objects.requireNonNull(plugin, "plugin == null");
            overrides.addAll(Objects.requireNonNullElse(plugin.typeOverrides(), List.of()));
            transformers.addAll(Objects.requireNonNullElse(plugin.transformers(), List.of()));
        }
        return new IrGen(overrides, transformers);
    }
}
