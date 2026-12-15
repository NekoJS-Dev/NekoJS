package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;

import java.util.Set;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;

/// Registers [PythonToJsCompiler] for the supported Python subset.
/// The compiler must register after the core plugin ([NekoJSPlugin#CORE_PRIORITY]).
@RegisterNekoJSPlugin
public final class PythonTranspilerPlugin implements NekoJSPlugin, ScriptCompilersPoint.Contributor {

    @Override
    public void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
        registrar.registerFrontend("nekojs:python", "1", "python", Set.of(".py"),
                new PythonToJsCompiler(),
                new FrontendSemantics(new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, "nekojs:python"),
                        FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of(FrontendSemantics.PYTHON_AUTHORING)));
    }
}
