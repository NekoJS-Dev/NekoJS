package com.tkisor.nekojs.core.module.cjs;

import java.util.List;

/// Static CommonJS dependencies and export hints from [CjsStaticAnalyzer].
public record CjsModuleRecord(
        /// Distinct dependency candidates in source order; empty if `require` appears shadowed.
        List<String> staticDependencies,
        /// Flags assignment to `module.exports` itself.
        boolean assignsModuleExports,
        /// Flags dotted access to `exports` or `module.exports`, including reads as well as writes.
        boolean assignsExportsMember,
        /// Flags an `__esModule` marker assigned `true` or `!0`.
        boolean hasEsmInteropMarker,
        /// A local binding or assignment makes static `require` calls unreliable.
        boolean shadowedRequire
) {
    public static final CjsModuleRecord EMPTY = new CjsModuleRecord(List.of(), false, false, false, false);

    public CjsModuleRecord {
        staticDependencies = List.copyOf(staticDependencies);
    }
}
