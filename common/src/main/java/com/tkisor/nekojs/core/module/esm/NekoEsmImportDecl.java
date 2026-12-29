package com.tkisor.nekojs.core.module.esm;

import java.util.List;

public record NekoEsmImportDecl(
        NekoEsmSpan span,
        String raw,
        Specifier request,
        String defaultName,
        String namespaceName,
        List<NekoEsmBinding> namedBindings,
        boolean sideEffectOnly,
        boolean deferred
) implements NekoEsmStatement {
    public NekoEsmImportDecl {
        namedBindings = namedBindings == null ? List.of() : List.copyOf(namedBindings);
    }
}
