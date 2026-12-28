package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.frontend.Compilation;
import com.tkisor.nekojs.core.compiler.frontend.CompileOptions;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.nio.file.Path;
import java.util.List;

/// Compiles one Python module. Parser and binding state never outlive the call.
public final class PythonToJsCompiler {
    private PythonToJsCompiler() {}

    public static Compilation compile(Path file, String sourceCode, CompileOptions options) {
        SourceText source = new SourceText(file, sourceCode, true);
        try {
            var origins = new PythonOrigins(source);
            var parser = new PythonParser(new PythonLexer(source).tokenize(), origins);
            var bindings = new PythonModuleBindings(parser.parseModule(), origins);
            var program = new PythonLowerer(bindings).lower(options.modulesAllowed());
            var writer = new MappedWriter(source);
            program.print(writer);
            return new Compilation(writer.finish(), List.of());
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("[NEKO-1033] python transpile failed in " + source.name()
                    + ": " + failure.getMessage(), failure);
        }
    }
}
