package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;

import java.nio.file.Path;
import java.util.List;

/// Transpiles the Python subset registered for `.py` by [PythonTranspilerPlugin].
/// [#compileDetailed] returns JavaScript and a statement-level [PythonSourceMap].
/// An [IllegalArgumentException] includes the file path and any position reported
/// by [PythonLexer], [PythonParser] or [PythonEmitter].
public final class PythonToJsCompiler implements IScriptCompiler {

    @Override
    public boolean canCompile(String extension) {
        if (extension == null) return false;
        String e = extension.toLowerCase();
        return e.equals(".py") || e.equals("py");
    }

    @Override
    public String compile(Path file, String sourceCode) throws Exception {
        return compileDetailed(file, sourceCode).code();
    }

    @Override
    public ScriptCompileResult compileDetailed(Path file, String sourceCode) throws Exception {
        try {
            List<PythonToken> tokens = new PythonLexer(sourceCode).tokenize();
            PythonParser parser = new PythonParser(tokens);
            PythonNode ast = parser.parseModule();
            PythonEmitter emitter = new PythonEmitter(parser.srcLines(), parser.srcColumns());
            String js = emitter.emit((PythonNode.Module) ast);
            int totalLines = countLines(js);
            // A basename alone would resolve relative to the generated module, not the original script.
            String authoredPath = file == null ? "python" : file.normalize().toString().replace('\\', '/');
            String sourceMap = PythonSourceMap.build(authoredPath, sourceCode, emitter.mappings(), totalLines);
            return new ScriptCompileResult(js, sourceMap);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("python transpile failed in " + file + ": " + e.getMessage(), e);
        }
    }

    private static int countLines(String s) {
        if (s == null || s.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') count++;
        return count;
    }
}
