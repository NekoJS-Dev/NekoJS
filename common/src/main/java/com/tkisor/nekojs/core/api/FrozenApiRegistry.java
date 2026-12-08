package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.surface.ApiEnvironmentSnapshot;
import com.tkisor.nekojs.api.surface.ApiResolutionException;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.ScriptTypeId;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/// Frozen managed API registry for one [EnvironmentKey], backing [ApiRuntimeView] lookups and dispatch.
public final class FrozenApiRegistry implements ApiRuntimeView {

    private final EnvironmentKey environmentKey;
    private final ApiEnvironmentSnapshot snapshot;
    private final Map<ApiSymbolId, ApiSymbol> symbolsById;
    private final Map<String, ApiSymbol> globals;
    private final Map<ApiSymbolId, Map<String, ApiInvoker>> invokerIndex;

    FrozenApiRegistry(
            EnvironmentKey environmentKey,
            ApiEnvironmentSnapshot snapshot,
            Map<ApiSymbolId, ApiSymbol> symbolsById,
            Map<String, ApiSymbol> globals,
            Map<ApiSymbolId, Map<String, ApiInvoker>> invokerIndex) {
        this.environmentKey = Objects.requireNonNull(environmentKey, "environmentKey");
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.symbolsById = Map.copyOf(symbolsById);
        this.globals = Map.copyOf(globals);
        this.invokerIndex = Map.copyOf(invokerIndex);
    }

    public Optional<ApiSymbol> find(ApiSymbolId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(symbolsById.get(id));
    }

    @Override
    public Optional<ApiSymbol> findSymbol(ApiSymbolId id) {
        return find(id);
    }

    public ApiSymbol require(ApiSymbolId id) {
        return find(id).orElseThrow(() ->
                new ApiResolutionException("SYMBOL_NOT_FOUND",
                        "Symbol not found: " + id,
                        Map.of("symbolId", id.value())));
    }

    public Map<String, ApiSymbol> globals(ScriptType type) {
        Objects.requireNonNull(type, "type");
        return globalsByScriptTypeId(ScriptTypeId.fromScriptType(type));
    }

    public Map<String, ApiSymbol> globalsByScriptTypeId(ScriptTypeId scriptTypeId) {
        Objects.requireNonNull(scriptTypeId, "scriptTypeId");
        if (environmentKey.scriptType() != scriptTypeId) {
            return Map.of();
        }
        return globals;
    }

    public ApiInvoker invoker(ApiSymbolId memberId, String signatureKey) {
        Objects.requireNonNull(memberId, "memberId");
        Objects.requireNonNull(signatureKey, "signatureKey");

        Map<String, ApiInvoker> invokers = invokerIndex.get(memberId);
        if (invokers == null) {
            throw new ApiResolutionException("INVOKER_NOT_FOUND",
                    "No invokers found for symbol " + memberId,
                    Map.of("symbolId", memberId.value()));
        }

        ApiInvoker invoker = invokers.get(signatureKey);
        if (invoker == null) {
            throw new ApiResolutionException("INVOKER_NOT_FOUND",
                    "No invoker found for signature " + signatureKey + " in symbol " + memberId,
                    Map.of("symbolId", memberId.value(), "signatureKey", signatureKey));
        }

        return invoker;
    }

    @Override
    public Map<String, ApiSymbol> symbolsByJsName(ScriptTypeId type) {
        return globalsByScriptTypeId(type);
    }

    @Override
    public ApiEnvironmentSnapshot environmentSnapshot() {
        return snapshot;
    }

    @Override
    public Set<String> memberNames(ApiSymbolId typeId) {
        Objects.requireNonNull(typeId, "typeId");
        return symbolsById.keySet().stream()
                .filter(id -> id.kind().equals("member")
                        && id.qualifiedName().startsWith(typeId.qualifiedName() + "."))
                .map(id -> {
                    String qualifiedName = id.qualifiedName();
                    int dotIndex = qualifiedName.indexOf('.', typeId.qualifiedName().length() + 1);
                    return dotIndex > 0 ? qualifiedName.substring(typeId.qualifiedName().length() + 1, dotIndex)
                            : qualifiedName.substring(typeId.qualifiedName().length() + 1);
                })
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Object invoke(ApiSymbolId memberId, String signatureKey,
                         Object receiver, List<Object> arguments) throws Exception {
        return invoker(memberId, signatureKey).invoke(receiver, arguments);
    }

    public EnvironmentKey environmentKey() {
        return environmentKey;
    }
}
