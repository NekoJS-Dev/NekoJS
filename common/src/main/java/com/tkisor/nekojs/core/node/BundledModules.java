package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;

import java.util.List;

import static com.tkisor.nekojs.api.module.ScriptModule.Format.BOOTSTRAP;
import static com.tkisor.nekojs.api.module.ScriptModule.Format.COMMON_JS;
import static com.tkisor.nekojs.api.module.ScriptModule.Format.RESOURCE;

/// The common plugin contributes its sources through the public module registrar.
/// Dependencies describe evaluation order even when another plugin registered first.
public final class BundledModules {
    private static final String ROOT = "/nekojs/node/";
    private static final String DEFINE = "nekojs:internal/define";
    private static final String LOADER = "nekojs:internal/script-loader";

    private BundledModules() {}

    public static void register(ScriptModuleRegistrar registrar) {
        registrar.register(bootstrap(DEFINE, "internal/define.js").build());
        registrar.register(bootstrap(LOADER, "internal/script-loader.js").requires(DEFINE).build());

        var modules = List.of(
                node("buffer"),
                node("crypto", "node:buffer"),
                node("fs", "node:buffer"),
                node("fs/promises", "node:fs"),
                node("path"),
                node("util"),
                node("assert"),
                node("assert/strict", "node:assert"),
                node("timers"),
                node("timers/promises", "node:timers"),
                node("test", "node:timers"),
                node("process", "node:timers"),
                node("events"),
                node("module", LOADER),
                node("os", "node:process"),
                module("nekojs/jsx-runtime", "jsx-runtime").build(),
                module("nekojs/jsx-dev-runtime", "jsx-dev-runtime").requires("nekojs/jsx-runtime").build(),
                module("nekojs", "jsx").requires("nekojs/jsx-runtime").build(),
                module("nekojs/jsx-workspace", "jsx-workspace").requires("nekojs/jsx-runtime").build(),
                module("nekojs:types", "types").build());

        var start = bootstrap("nekojs:internal/bootstrap", "bootstrap.js").requires(LOADER);
        for (var module : modules) {
            registrar.register(module);
            start.requires(module.id());
        }
        registrar.register(start.build());
        registrar.register(ScriptModule.builder("nekojs:internal/error-dashboard")
                .resource(BundledModules.class, "/nekojs/builtin-ui/error-dashboard.tsx")
                .frontend("nekojs:tsx").format(RESOURCE).build());
    }

    private static ScriptModule.Builder bootstrap(String id, String file) {
        return ScriptModule.builder(id).resource(BundledModules.class, ROOT + file)
                .frontend("nekojs:javascript").format(BOOTSTRAP);
    }

    private static ScriptModule node(String name, String... dependencies) {
        var module = module("node:" + name, name).alias(name);
        for (String id : dependencies) module.requires(id);
        return module.build();
    }

    private static ScriptModule.Builder module(String id, String name) {
        return ScriptModule.builder(id).resource(BundledModules.class, ROOT + "modules/" + name + ".ts")
                .frontend("nekojs:typescript").format(COMMON_JS).requires(DEFINE);
    }
}
