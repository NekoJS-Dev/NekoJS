package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;

import java.nio.file.Path;
import java.util.Set;

/// Registered script language binding a language id and file extensions to an [IScriptCompiler].
public record NekoScriptLanguage(
        String id,
        Set<String> extensions,
        IScriptCompiler compiler
) {
    public NekoScriptLanguage {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Script language id must not be blank");
        }
        if (compiler == null) {
            throw new IllegalArgumentException("Script language compiler must not be null");
        }
        extensions = extensions == null ? Set.of() : Set.copyOf(extensions);
    }

    /// Compiles a source file using this language's compiler, forwarding the JSX runtime setting when supported.
    public ScriptCompileResult compile(Path file, String sourceCode, boolean jsxAutomaticRuntime) throws Exception {
        if (compiler instanceof JsxRuntimeAwareCompiler jsxCompiler) {
            return jsxCompiler.compileDetailed(file, sourceCode, jsxAutomaticRuntime);
        }
        return compiler.compileDetailed(file, sourceCode);
    }
}
