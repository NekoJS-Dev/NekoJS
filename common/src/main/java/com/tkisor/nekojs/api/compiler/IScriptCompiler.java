package com.tkisor.nekojs.api.compiler;

import java.nio.file.Path;

/// Compiles an authored file or bundled module to JavaScript. The runtime may invoke a compiler
/// concurrently. Return source diagnostics with the artifact or throw [NekoCompileException]
/// to reject the source at an authored location.
@FunctionalInterface
public interface IScriptCompiler {
    ScriptCompileResult compile(Path file, String source, CompileOptions options) throws Exception;

    /// Only registrations without declared extensions need dynamic extension matching.
    default boolean canCompile(String extension) {
        return false;
    }
}
