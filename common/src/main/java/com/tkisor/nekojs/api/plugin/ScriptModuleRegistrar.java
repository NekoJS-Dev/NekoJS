package com.tkisor.nekojs.api.plugin;

import com.tkisor.nekojs.api.module.ScriptModule;

/// Registers one source and its public aliases, dependencies and optional type refinements.
/// All languages use this hook. Each module is bound to its frontend after collection finishes.
@FunctionalInterface
public interface ScriptModuleRegistrar {
    void register(ScriptModule module);
}
