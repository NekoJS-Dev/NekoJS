package com.tkisor.nekojs.api.surface;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/// A managed API symbol contribution binding one [ApiSymbolId] to its supported [ScriptTypeId] set,
/// declared [ApiSignature] overloads, and runtime [ApiCallHandler].
public record ApiContribution(
        ApiSymbolId symbolId,
        Set<ScriptTypeId> scriptTypes,
        List<ApiSignature> signatures,
        ApiCallHandler handler
) {
    public ApiContribution {
        Objects.requireNonNull(symbolId, "symbolId");
        scriptTypes = Set.copyOf(scriptTypes == null ? Set.of() : scriptTypes);
        signatures = List.copyOf(signatures == null ? List.of() : signatures);
        Objects.requireNonNull(handler, "handler");
        if (signatures.isEmpty()) {
            throw new IllegalArgumentException("contribution must have at least one signature");
        }
    }

    public static ApiContribution symbol(
            ApiSymbolId symbolId,
            Set<ScriptTypeId> scriptTypes,
            List<ApiSignature> signatures,
            ApiCallHandler handler) {
        return new ApiContribution(symbolId, scriptTypes, signatures, handler);
    }
}
