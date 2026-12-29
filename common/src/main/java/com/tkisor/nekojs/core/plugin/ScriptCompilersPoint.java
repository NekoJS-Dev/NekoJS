package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;

/// Built-in extension point `nekojs:script_compilers`. The accumulator is the
/// [ScriptCompilerRegistry] itself, exposed to plugins through [ScriptCompilerRegistrar], and the
/// merge policy is append.
public final class ScriptCompilersPoint {

    /// Extension point id.
    public static final String ID = "nekojs:script_compilers";

    private ScriptCompilersPoint() {}

    /// Standalone tools use the same registration hooks as the loader without starting a runtime.
    public static ScriptCompilerRegistry bundled() {
        return Bundled.REGISTRY;
    }

    /// Create a writable standalone registry for hosts which add their own plugins before freezing.
    public static ScriptCompilerRegistry createBundledRegistry() {
        var registry = ScriptCompilerRegistry.createRuntimeRegistry();
        new NekoCommonBuiltinPlugin().registerScriptCompilers(registry);
        new PythonTranspilerPlugin().registerScriptCompilers(registry);
        return registry;
    }

    private static final class Bundled {
        static final ScriptCompilerRegistry REGISTRY = createBundledRegistry();

        static {
            REGISTRY.freeze();
        }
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
