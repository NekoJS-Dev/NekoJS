package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.api.module.ModuleNames;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;

import java.util.List;
import java.util.Optional;

/// Standard imports and explicit plugin imports share the module catalog and Probe projection.
final class PythonImports {
    private static final String ROOT = "/nekojs/compiler/python/stdlib/";

    private PythonImports() {}

    static void register(ScriptModuleRegistrar registrar) {
        for (String name : List.of("math", "json", "typing")) registrar.register(typescript(name).build());
        registrar.register(typescript("asyncio").requires("node:timers/promises").build());
        for (String name : List.of("statistics", "itertools")) {
            registrar.register(ScriptModule.builder("python:" + name)
                    .resource(PythonImports.class, ROOT + name + ".py").frontend("nekojs:python").build());
        }
    }

    private static ScriptModule.Builder typescript(String name) {
        return ScriptModule.builder("python:" + name).resource(PythonImports.class, ROOT + name + ".ts")
                .frontend("nekojs:typescript").format(ScriptModule.Format.COMMON_JS);
    }

    /// Only a registered python: route can claim an unqualified import. Explicit
    /// relative imports always go to the local file even when its name is shared.
    static Optional<String> specifier(String dotted, ModuleIndex modules) {
        if (dotted.startsWith(".")) return Optional.empty();
        var explicit = ModuleNames.fromPythonPath(dotted);
        if (explicit.isPresent()) return explicit;
        String id = "python:" + dotted.replace('.', '/');
        return modules.resolve(id).isPresent() ? Optional.of(id) : Optional.empty();
    }
}
