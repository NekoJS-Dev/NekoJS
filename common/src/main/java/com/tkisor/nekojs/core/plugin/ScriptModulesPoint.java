package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.core.module.ScriptModuleCatalog;

import java.util.function.Function;

/// Collects bundled and external modules after every frontend has been registered.
public final class ScriptModulesPoint {
    public static final String ID = "nekojs:script_modules";

    private ScriptModulesPoint() {}

    public interface Contributor extends NekoJSPlugin {
        @Override
        void registerScriptModules(ScriptModuleRegistrar registrar);
    }

    static NekoExtensionPoint<ScriptModuleCatalog> point(Function<NekoJSPlugin, String> owners) {
        return NekoExtensionPoint.builder(ID)
                .dependsOn(ScriptCompilersPoint.POINT)
                .initializer(context -> new ScriptModuleCatalog.Builder(context.resultOrThrow(ScriptCompilersPoint.POINT)))
                .collector((plugin, catalog) -> {
                    String owner = owners.apply(plugin);
                    plugin.registerScriptModules(catalog.scopedTo(
                            owner == null || owner.isBlank() ? plugin.getClass().getName() : owner));
                })
                .finisher(ScriptModuleCatalog.Builder::freeze)
                .build();
    }

    /// Standalone tools have no loader. They use the same module and frontend registrations.
    public static ScriptModuleCatalog bundled() {
        return Bundled.CATALOG;
    }

    private static final class Bundled {
        static final ScriptModuleCatalog CATALOG = collect();

        private static ScriptModuleCatalog collect() {
            var builder = new ScriptModuleCatalog.Builder(ScriptCompilersPoint.bundled());
            new NekoCommonBuiltinPlugin().registerScriptModules(builder.scopedTo("nekojs"));
            new PythonTranspilerPlugin().registerScriptModules(builder.scopedTo("nekojs"));
            return builder.freeze();
        }
    }
}
