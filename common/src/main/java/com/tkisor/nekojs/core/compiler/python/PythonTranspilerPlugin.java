package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.core.compiler.BuiltinFrontend;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;

/// Registers [PythonToJsCompiler] for the supported Python subset.
/// The compiler must register after the core plugin ([NekoJSPlugin#CORE_PRIORITY]).
@RegisterNekoJSPlugin
public final class PythonTranspilerPlugin implements NekoJSPlugin, ScriptCompilersPoint.Contributor {

    @Override
    public void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
        BuiltinFrontend.PYTHON.register(registrar);
    }
}
