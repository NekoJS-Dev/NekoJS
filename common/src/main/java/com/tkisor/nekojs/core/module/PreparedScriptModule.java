package com.tkisor.nekojs.core.module;

import com.google.gson.Gson;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.module.esm.NekoEsmModuleAst;
import com.tkisor.nekojs.core.module.esm.NekoEsmParser;
import graal.graalvm.polyglot.Source;

import java.nio.file.Path;
import java.util.List;

/// Context-independent compiled source. Import resolution and execution belong to each session.
record PreparedScriptModule(Source source, NekoEsmModuleAst syntax) {
    private static final Gson JSON = new Gson();

    static PreparedScriptModule prepare(ScriptModuleCatalog.Binding binding, ModuleIndex index) {
        ScriptModule module = binding.module();
        if (module.format() == ScriptModule.Format.RESOURCE) {
            throw new IllegalArgumentException("[NEKO-1038] A private resource cannot be installed: " + module.id());
        }
        String code = binding.compile(CompileOptions.builtin(CompileOptions.Purpose.SCRIPT_MODULE).withModules(index));
        NekoEsmModuleAst syntax = null;
        if (module.format() == ScriptModule.Format.COMMON_JS) {
            code = commonJs(module, code);
        } else if (module.format() == ScriptModule.Format.ES_MODULE) {
            syntax = new NekoEsmParser(Path.of(module.filename()), code).parse();
            if (syntax.topLevelAwait()) {
                throw new IllegalArgumentException("[NEKO-1038] A synchronous script module cannot use top-level await: " + module.id());
            }
        }
        return new PreparedScriptModule(Source.newBuilder("js", code, module.filename()).buildLiteral(), syntax);
    }

    List<String> imports() {
        return syntax == null ? List.of() : syntax.staticDependencySpecifiers();
    }

    private static String commonJs(ScriptModule module, String code) {
        String filename = module.filename().replace('\\', '/');
        int slash = filename.lastIndexOf('/');
        String directory = slash < 0 ? "." : filename.substring(0, slash);
        return "(function(module) {\n"
                + "(function(exports, require, module, __filename, __dirname) {\n" + code
                + "\n}).call(module.exports, module.exports, globalThis.__nekoScriptRequire, module, "
                + JSON.toJson(filename) + ", " + JSON.toJson(directory) + ");\n"
                + "return module.exports;\n"
                + "})({ exports: {} });\n";
    }

    static Source namespaceSource(ScriptModule module, String uri) {
        // Return the same namespace with either setting of js.esm-eval-returns-exports.
        String script = "import * as namespace from " + JSON.toJson(uri) + ";\n"
                + "export { namespace };\n({ namespace });\n";
        return Source.newBuilder("js", script, module.filename() + "#namespace")
                .mimeType("application/javascript+module").buildLiteral();
    }
}
