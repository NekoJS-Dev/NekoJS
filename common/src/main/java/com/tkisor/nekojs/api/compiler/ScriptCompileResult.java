package com.tkisor.nekojs.api.compiler;

/// Compiled JavaScript output and optional v3 source map produced by an [IScriptCompiler].
public record ScriptCompileResult(String code, String sourceMap) {
    public ScriptCompileResult {
        if (code == null) {
            code = "";
        }
    }

    /// Creates a compile result carrying JavaScript code without a source map.
    public static ScriptCompileResult codeOnly(String code) {
        return new ScriptCompileResult(code, null);
    }
}
