package com.tkisor.nekojs.api.plugin;

import com.tkisor.nekojs.api.catalog.TypeDocsRegister;

/// Registers plugin-provided JavaScript modules. A plugin ships CommonJS-style modules that scripts
/// load with `require('moduleId')` or that other modules depend on.
///
/// Usage inside the `registerNodeModules` extension point:
/// ```java
/// registry.register("mymod:hello", "module.exports = { greet: (name) => `hi ${name}` }");
/// ```
///
/// Completion declarations are registered separately by the plugin through
/// [TypeDocsRegister#registerManualDeclaration] as `declare module 'mymod:hello' {...}`;
/// Probe writes them to `@manual/index.d.ts`.
public interface NodeModuleRegister {
    /// Registers a CommonJS module source under the given specifier.
    ///
    /// @param moduleId specifier used for `require`/`import`, such as `"mymod:utils"` or `"mymod/utils"`
    /// @param source   CommonJS module source (uses `module.exports` / `exports`)
    void register(String moduleId, String source);
}
