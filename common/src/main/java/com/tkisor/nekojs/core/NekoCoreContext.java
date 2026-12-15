package com.tkisor.nekojs.core;

import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.ErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import graal.graalvm.polyglot.Engine;

/// Carries shared dependencies to the composition root and factories.
/// Pass each consumer only the dependencies it needs.
public record NekoCoreContext(
        Engine engine,
        SandboxConfig sandboxConfig,
        ClassFilter classFilter,
        ErrorTracker errorTracker
) {
}
