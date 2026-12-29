package com.tkisor.nekojs.core.module;

import com.google.gson.Gson;
import com.tkisor.nekojs.api.module.ModuleContract;
import com.tkisor.nekojs.api.module.ScriptModule;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Source;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Set;

/// Installs each registered script module exactly once per GraalJS context. No module can execute
/// until the complete dependency graph, including generated static imports, is available.
public final class ScriptModuleInstaller {
    private static final Gson JSON = new Gson();
    // The host keeps the sole publisher. Even the first bootstrap sees a closed set of routes.
    private static final Source REGISTRY = Source.newBuilder("js", """
            groups => {
                const values = Object.create(null)
                const table = Object.create(null)
                const has = Object.hasOwn
                for (const names of JSON.parse(groups)) {
                    const id = names[0]
                    const get = () => {
                        if (!has(values, id)) throw new Error('[NEKO-1038] Script module is not initialized: ' + id)
                        return values[id]
                    }
                    for (const name of names) Object.defineProperty(table, name, { enumerable: true, get })
                }
                const require = name => {
                    const id = String(name)
                    if (!has(table, id)) throw new Error('[NEKO-1038] Unknown script module: ' + id)
                    return table[id]
                }
                Object.defineProperties(globalThis, {
                    __nekoScriptModules: { value: Object.freeze(table) },
                    __nekoScriptRequire: { value: require }
                })
                return (id, value) => { values[id] = value }
            }
            """, "nekojs:script-module-registry").buildLiteral();

    private ScriptModuleInstaller() {}

    public static void install(Context context, NekoScriptModuleLoaderHost host, NekoModulePipelineCache cache) {
        var catalog = cache.moduleCatalog();
        var compiled = new LinkedHashMap<String, PreparedScriptModule>();
        for (var binding : catalog.installationOrder()) {
            String id = binding.module().id();
            try {
                compiled.put(id, cache.prepareScriptModule(id));
            } catch (RuntimeException failure) {
                throw failed(binding, failure);
            }
        }
        var order = catalog.installationOrder(binding -> compiled.get(binding.module().id()).imports());
        var routes = catalog.contracts().stream().map(ModuleContract::specifiers).toList();
        var publish = context.eval(REGISTRY).execute(JSON.toJson(routes));
        var rewriter = host.esmRewriter();
        for (var binding : order) {
            var module = binding.module();
            var prepared = compiled.get(module.id());
            try {
                switch (module.format()) {
                    case BOOTSTRAP -> context.eval(prepared.source());
                    case COMMON_JS -> {
                        var exports = context.eval(prepared.source());
                        publish.executeVoid(module.id(), exports);
                        rewriter.registerCommonJs(module, exports != null && exports.hasMembers()
                                ? exports.getMemberKeys() : Set.of());
                    }
                    case ES_MODULE -> {
                        var uri = rewriter.registerScriptModule(module, prepared);
                        var exports = context.eval(PreparedScriptModule.namespaceSource(module, uri.toString()));
                        publish.executeVoid(module.id(), exports.getMember("namespace"));
                    }
                    case RESOURCE -> throw new IllegalStateException("Unexpected private resource in installation order");
                }
            } catch (IOException | RuntimeException failure) {
                throw failed(binding, failure);
            }
        }
    }

    private static IllegalStateException failed(ScriptModuleCatalog.Binding binding, Exception cause) {
        ScriptModule module = binding.module();
        return new IllegalStateException("[NEKO-1038] Failed to install script module " + module.id()
                + " (" + module.filename() + ", frontend " + binding.capture().frontend().id()
                + "): " + cause.getMessage(), cause);
    }
}
