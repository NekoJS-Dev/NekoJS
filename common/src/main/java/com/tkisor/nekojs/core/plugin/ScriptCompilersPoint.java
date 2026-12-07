package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;

/// Built-in extension point `nekojs:script_compilers`. The accumulator is the
/// [ScriptCompilerRegistry] itself, exposed to plugins through [ScriptCompilerRegistrar], and the
/// merge policy is append.
public final class ScriptCompilersPoint {

    /// Extension point id.
    public static final String ID = "nekojs:script_compilers";

    private ScriptCompilersPoint() {
    }

    /// Explicit declaration form: the plugin is collected by the `nekojs:script_compilers`
    /// extension point, with the same result as overriding the matching [NekoJSPlugin] hook directly.
    public interface Contributor extends NekoJSPlugin {

        /// Registers a script compiler for a language. The compiler runs when scripts load and when
        /// they hot reload.
        default void registerScriptCompilers(ScriptCompilerRegistrar registry) {
        }
    }

    /// The extension point definition, registered from the [NekoBuiltinPointsPlugin] list.
    public static final NekoExtensionPoint<ScriptCompilerRegistry> POINT =
            NekoExtensionPoint.builder(ID)
                    .initializer(context -> ScriptCompilerRegistry.createRuntimeRegistry())
                    .collector(NekoJSPlugin::registerScriptCompilers)
                    .finisher(registry -> {
                        registry.freeze();
                        return registry;
                    })
                    .build();
}
