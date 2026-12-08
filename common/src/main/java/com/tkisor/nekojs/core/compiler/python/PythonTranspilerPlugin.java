package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;

import java.util.Set;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;

/// Self-registering built-in plugin exposing Python (a `.py` subset -> JS) as a NekoJS
/// script language via [PythonToJsCompiler].
///
/// Lives under `com.tkisor.nekojs.*` so it is auto-discovered on every platform: NeoForge's ASM
/// annotation scan picks it up from the embedded `common` classes, and Fabric loads it via its
/// built-in plugin list. Uses the default priority (`1000`), so it registers after
/// `NekoJSCorePlugin` ([NekoJSPlugin#CORE_PRIORITY]).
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
