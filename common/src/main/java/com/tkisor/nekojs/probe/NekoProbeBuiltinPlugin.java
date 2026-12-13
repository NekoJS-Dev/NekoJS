package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.probe.backend.typescript.TypeScriptProbeBackend;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.probe.backend.python.PythonProbeBackend;
import com.tkisor.nekojs.core.plugin.ProbeBackendsPoint;

/// Registers TypeScript and Python via [NekoJSPlugin#registerProbeBackends].
/// Commands look up the default backend by the fixed pair `("typescript", "builtin")`.
///
/// @see ProbeBackendRegistry#lock()
@RegisterNekoJSPlugin
public final class NekoProbeBuiltinPlugin implements NekoJSPlugin, ProbeBackendsPoint.Contributor {

    @Override
    public void registerProbeBackends(ProbeBackendRegistry registry) {
        registry.register(new TypeScriptProbeBackend(), "NekoJS (built-in)");
        registry.register(new PythonProbeBackend(), "NekoJS (built-in)");
    }
}
