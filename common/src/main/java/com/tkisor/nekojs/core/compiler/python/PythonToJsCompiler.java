package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.nio.file.Path;
import java.util.List;

/// Compiles one Python module. Parser and binding state never outlive the call.
public final class PythonToJsCompiler {
    private PythonToJsCompiler() {}

    private static PythonModuleBindings parse(SourceText source, ModuleIndex modules) {
        var origins = new PythonOrigins(source);
        var parser = new PythonParser(new PythonLexer(source).tokenize(), origins);
        return new PythonModuleBindings(parser.parseModule(), origins, modules);
    }

    public static ModuleApi describe(Path file, String sourceCode) {
        return PythonModuleApi.describe(parse(new SourceText(file, sourceCode, true), ModuleIndex.empty()));
    }

    public static ScriptCompileResult compile(Path file, String sourceCode, CompileOptions options) {
        SourceText source = new SourceText(file, sourceCode, true);
        try {
            var program = new PythonLowerer(parse(source, options.modules())).lower(options.modulesAllowed());
            var writer = new MappedWriter(source);
            program.print(writer);
            return writer.finish(List.of());
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("[NEKO-1033] python transpile failed in " + source.name()
                    + ": " + failure.getMessage(), failure);
        }
    }
}
