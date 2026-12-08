package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;

import java.nio.file.Path;

/// Internal [IScriptCompiler] capability for JSX/TSX frontends whose lowered output depends on
/// whether the automatic or classic JSX runtime is enabled.
public interface JsxRuntimeAwareCompiler extends IScriptCompiler {
    /// Compiles a source file using the automatic (`true`) or classic (`false`) JSX runtime.
    ScriptCompileResult compileDetailed(Path file, String sourceCode, boolean jsxAutomaticRuntime) throws Exception;
}
