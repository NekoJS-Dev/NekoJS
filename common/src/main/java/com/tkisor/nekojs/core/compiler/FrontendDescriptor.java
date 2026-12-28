package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.FrontendSemantics;

import java.util.Set;

/// Stable frontend identity and semantic capabilities independent of automatic registration order.
public record FrontendDescriptor(String id, String languageId, Set<String> extensions,
                                 String implementationRevision, FrontendSemantics semantics) {
    public FrontendDescriptor {
        extensions = Set.copyOf(extensions);
    }
}
