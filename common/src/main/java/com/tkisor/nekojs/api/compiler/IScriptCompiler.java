package com.tkisor.nekojs.api.compiler;

import com.tkisor.nekojs.api.module.ModuleApi;

import java.nio.file.Path;

/// Compiles an authored file or bundled module to JavaScript. The runtime may invoke a compiler
/// concurrently. Return source diagnostics with the artifact or throw [NekoCompileException]
/// to reject the source at an authored location.
@FunctionalInterface
public interface IScriptCompiler {
    ScriptCompileResult compile(Path file, String source, CompileOptions options) throws Exception;

    /// Returns the script module's public declarations from authored source, before type erasure.
    /// Do not evaluate the module or load guest dependencies here. The host can request a contract
    /// before creating any script context. Explicit module declarations can supplement the result.
    /// A frontend without static analysis may leave this empty.
    default ModuleApi describe(Path file, String source, CompileOptions options) throws Exception {
        return ModuleApi.empty();
    }

    /// Only registrations without declared extensions need dynamic extension matching.
    default boolean canCompile(String extension) {
        return false;
    }
}
