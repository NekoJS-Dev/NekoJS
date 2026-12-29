package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;

import java.nio.file.Path;
import java.util.Set;

/// Registers [PythonToJsCompiler] for the supported Python subset.
@RegisterNekoJSPlugin
public final class PythonTranspilerPlugin implements NekoJSPlugin, ScriptCompilersPoint.Contributor, IScriptCompiler {

    @Override
    public void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
        var source = new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, "nekojs:python");
        var semantics = new FrontendSemantics(source, FrontendSemantics.JAVASCRIPT_OUTPUT,
                Set.of(FrontendSemantics.PYTHON_AUTHORING), FrontendSemantics.CachePolicy.REUSABLE);
        registrar.registerFrontend("nekojs:python", "4", "python", Set.of(".py"), this, semantics);
    }

    @Override
    public ScriptCompileResult compile(Path file, String source, CompileOptions options) {
        return PythonToJsCompiler.compile(file, source, options);
    }

    @Override
    public ModuleApi describe(Path file, String source, CompileOptions options) {
        return PythonToJsCompiler.describe(file, source);
    }
}
