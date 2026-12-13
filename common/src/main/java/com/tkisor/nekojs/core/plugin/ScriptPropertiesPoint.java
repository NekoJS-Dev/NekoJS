package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

/// Each bootstrap calls [#point(ScriptPropertyRegistry)] with its own [ScriptPropertyRegistry].
public final class ScriptPropertiesPoint {

    /** Extension point id. */
    public static final String ID = "nekojs:script_properties";

    private ScriptPropertiesPoint() {
    }

    /** Explicit declaration form: the plugin is collected by the {@code nekojs:script_properties} extension point, the
     * same result as overriding the matching NekoJSPlugin hook directly. */
    public interface Contributor extends NekoJSPlugin {

        /// Registers script properties, such as file header properties like `AFTER`, `MODLOADED`,
        /// `DISABLE`, and `PRIORITY`.
        default void registerScriptProperties(ScriptPropertyRegistry registry) {
        }
    }

    /// The extension point definition, built when the [NekoBuiltinPointsPlugin] list is registered.
    public static NekoExtensionPoint<ScriptPropertyRegistry> point(
            ScriptPropertyRegistry scriptProperties) {
        return NekoExtensionPoint.builder(ID)
                .initializer(context -> scriptProperties)
                .collector(NekoJSPlugin::registerScriptProperties)
                .finisher(registry -> {
                    if (registry instanceof ScriptPropertyRegistry.Impl impl) {
                        impl.freeze();
                    }
                    return registry;
                })
                .build();
    }
}
