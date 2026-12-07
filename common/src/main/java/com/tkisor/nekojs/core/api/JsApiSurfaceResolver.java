package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.surface.ApiCallContext;
import com.tkisor.nekojs.api.surface.ApiContribution;
import com.tkisor.nekojs.api.surface.ApiEnvironmentSnapshot;
import com.tkisor.nekojs.api.surface.ApiResolutionException;
import com.tkisor.nekojs.api.surface.ApiSignature;
import com.tkisor.nekojs.api.surface.ApiSurfaceSnapshot;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.LegacyGlobalReservation;
import com.tkisor.nekojs.api.surface.ScriptTypeId;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/// Resolves and freezes the managed API surface for one [EnvironmentKey].
///
/// Contributions are filtered by [EnvironmentKey#scriptType()] before collision checks, signature
/// validation, surface assembly, and invoker indexing, so symbols scoped to one script environment
/// cannot leak into another.
public final class JsApiSurfaceResolver {

    private JsApiSurfaceResolver() {
    }

    public static FrozenApiRegistry resolve(
            EnvironmentKey environmentKey,
            List<ApiSymbol> coreSymbols,
            ApiContributionRegistry contributions,
            List<LegacyGlobalReservation> legacyReservations) {

        Objects.requireNonNull(environmentKey, "environmentKey");
        Objects.requireNonNull(coreSymbols, "coreSymbols");
        Objects.requireNonNull(contributions, "contributions");
        Objects.requireNonNull(legacyReservations, "legacyReservations");

        validateSymbolTypeClosure(coreSymbols);

        List<ApiContribution> allContributions = contributions.symbolContributions();
        Set<ApiSymbolId> allContributedSymbols = new HashSet<>();
        for (ApiContribution contrib : allContributions) {
            allContributedSymbols.add(contrib.symbolId());
        }

        ScriptTypeId targetScriptType = environmentKey.scriptType();
        List<ApiContribution> matchingContributions = allContributions.stream()
                .filter(contrib -> targetScriptType != null && contrib.scriptTypes().contains(targetScriptType))
                .toList();

        validateLegacyReservations(matchingContributions, legacyReservations);

        Map<ApiSymbolId, List<ApiContribution>> contributionsBySymbol = new LinkedHashMap<>();
        for (ApiContribution contrib : matchingContributions) {
            contributionsBySymbol
                    .computeIfAbsent(contrib.symbolId(), ignored -> new ArrayList<>())
                    .add(contrib);
        }

        Map<ApiSymbolId, Map<String, ApiSignature>> coreSignaturesBySymbol = indexCoreSignatures(coreSymbols);
        validateContributionsAgainstCoreSymbols(contributionsBySymbol, coreSignaturesBySymbol);

        Map<ApiSymbolId, ApiSymbol> mergedSymbols = buildMergedSymbols(
                coreSignaturesBySymbol, allContributedSymbols, contributionsBySymbol);

        validateRawTypeLeaks(mergedSymbols);

        Map<String, ApiSymbol> globals = new LinkedHashMap<>();
        Map<ApiSymbolId, Map<String, ApiInvoker>> invokerIndex = new LinkedHashMap<>();

        for (Map.Entry<ApiSymbolId, ApiSymbol> entry : mergedSymbols.entrySet()) {
            ApiSymbolId symbolId = entry.getKey();
            ApiSymbol symbol = entry.getValue();
            List<ApiContribution> contribs = contributionsBySymbol.getOrDefault(symbolId, List.of());

            if ("global".equals(symbolId.kind()) && !contribs.isEmpty()) {
                globals.put(symbolId.qualifiedName(), symbol);
            }

            if (!contribs.isEmpty()) {
                Map<String, ApiInvoker> symbolInvokers =
                        invokerIndex.computeIfAbsent(symbolId, ignored -> new LinkedHashMap<>());
                for (ApiContribution contrib : contribs) {
                    for (ApiSignature sig : contrib.signatures()) {
                        symbolInvokers.put(sig.callKey(), createInvoker(contrib, sig, environmentKey));
                    }
                }
            }
        }

        pruneOrphanedMembers(
                coreSignaturesBySymbol.keySet(), allContributedSymbols, globals, mergedSymbols, invokerIndex);

        ApiSurfaceSnapshot surfaceSnapshot = new ApiSurfaceSnapshot(
                List.copyOf(mergedSymbols.values()),
                environmentKey);
        ApiEnvironmentSnapshot snapshot = new ApiEnvironmentSnapshot(environmentKey, surfaceSnapshot);

        return new FrozenApiRegistry(environmentKey, snapshot, mergedSymbols, globals, invokerIndex);
    }

    private static void validateLegacyReservations(
            List<ApiContribution> matchingContributions,
            List<LegacyGlobalReservation> reservations) {
        if (reservations.isEmpty()) return;

        Set<String> reservedNames = new HashSet<>();
        for (LegacyGlobalReservation reservation : reservations) {
            reservedNames.add(reservation.globalName());
        }

        for (ApiContribution contrib : matchingContributions) {
            ApiSymbolId symbolId = contrib.symbolId();
            if ("global".equals(symbolId.kind()) && reservedNames.contains(symbolId.qualifiedName())) {
                String name = symbolId.qualifiedName();
                throw new ApiResolutionException("LEGACY_NAME_COLLISION",
                        "Managed global '" + name + "' collides with legacy reservation",
                        Map.of("name", name));
            }
        }
    }

    private static void validateSymbolTypeClosure(List<ApiSymbol> symbols) {
        Set<String> declaredTypes = new HashSet<>();
        for (ApiSymbol symbol : symbols) {
            if ("member".equals(symbol.id().kind())) {
                String name = symbol.id().qualifiedName();
                int separator = name.lastIndexOf('.');
                if (separator > 0) declaredTypes.add(name.substring(0, separator));
            }
        }
        for (ApiSymbol symbol : symbols) {
            for (ApiSignature signature : symbol.signatures()) {
                signature.parameters().forEach(parameter ->
                        validateResolvedType(parameter.type(), symbol.id(), declaredTypes));
                validateResolvedType(signature.returnType(), symbol.id(), declaredTypes);
            }
        }
    }

    private static void validateResolvedType(
            ApiTypeRef type,
            ApiSymbolId symbolId,
            Set<String> declaredTypes) {
        if (type.kind() == ApiTypeRef.Kind.SYMBOL) {
            ApiSymbolId reference = ApiSymbolId.parse(type.name());
            if (!"type".equals(reference.kind()) || !declaredTypes.contains(reference.qualifiedName())) {
                throw new ApiResolutionException(
                        "UNRESOLVED_TYPE_REFERENCE",
                        "Unresolved type reference '" + type.name() + "' in " + symbolId,
                        Map.of("symbolId", symbolId.value(), "type", type.name()));
            }
        }
        type.arguments().forEach(argument -> validateResolvedType(argument, symbolId, declaredTypes));
        if (type.callbackSignature() != null) {
            type.callbackSignature().parameters().forEach(parameter ->
                    validateResolvedType(parameter.type(), symbolId, declaredTypes));
            validateResolvedType(type.callbackSignature().returnType(), symbolId, declaredTypes);
        }
    }

    private static Map<ApiSymbolId, Map<String, ApiSignature>> indexCoreSignatures(List<ApiSymbol> coreSymbols) {
        Map<ApiSymbolId, Map<String, ApiSignature>> result = new LinkedHashMap<>();
        for (ApiSymbol symbol : coreSymbols) {
            ApiSymbolId symbolId = symbol.id();
            Map<String, ApiSignature> byCallKey =
                    result.computeIfAbsent(symbolId, ignored -> new LinkedHashMap<>());
            for (ApiSignature sig : symbol.signatures()) {
                if (byCallKey.putIfAbsent(sig.callKey(), sig) != null) {
                    throw new ApiResolutionException("DUPLICATE_CALL_KEY",
                            "Duplicate declared callKey " + sig.callKey() + " in core symbol " + symbolId,
                            Map.of("symbolId", symbolId.value(), "callKey", sig.callKey()));
                }
            }
        }
        return result;
    }

    private static void validateContributionsAgainstCoreSymbols(
            Map<ApiSymbolId, List<ApiContribution>> contributions,
            Map<ApiSymbolId, Map<String, ApiSignature>> coreSignatures) {

        for (Map.Entry<ApiSymbolId, List<ApiContribution>> entry : contributions.entrySet()) {
            ApiSymbolId symbolId = entry.getKey();
            Map<String, ApiSignature> declaredByCallKey = coreSignatures.get(symbolId);

            if (declaredByCallKey == null) {
                throw new ApiResolutionException("CONTRIBUTION_NO_CONTRACT",
                        "No core symbol found for " + symbolId,
                        Map.of("symbolId", symbolId.value()));
            }

            Set<String> seenCallKeys = new HashSet<>();
            for (ApiContribution contrib : entry.getValue()) {
                for (ApiSignature sig : contrib.signatures()) {
                    if (!seenCallKeys.add(sig.callKey())) {
                        throw new ApiResolutionException("DUPLICATE_CALL_KEY",
                                "Duplicate callKey " + sig.callKey() + " in symbol " + symbolId,
                                Map.of("symbolId", symbolId.value(), "callKey", sig.callKey()));
                    }
                    ApiSignature declared = declaredByCallKey.get(sig.callKey());
                    if (declared == null) {
                        throw new ApiResolutionException("UNDECLARED_SIGNATURE",
                                "Undeclared callKey " + sig.callKey() + " in symbol " + symbolId,
                                Map.of("symbolId", symbolId.value(), "callKey", sig.callKey()));
                    }
                    if (!declared.compatibilityKey().equals(sig.compatibilityKey())
                            || declared.isConstructor() != sig.isConstructor()) {
                        throw new ApiResolutionException("SIGNATURE_MISMATCH",
                                "Signature mismatch for " + symbolId + ": expected "
                                        + formatSignature(declared) + ", got " + formatSignature(sig),
                                Map.of("symbolId", symbolId.value(), "callKey", sig.callKey()));
                    }
                }
            }
        }
    }

    private static String formatSignature(ApiSignature signature) {
        return (signature.isConstructor() ? "new " : "") + signature.compatibilityKey();
    }

    private static Map<ApiSymbolId, ApiSymbol> buildMergedSymbols(
            Map<ApiSymbolId, Map<String, ApiSignature>> coreSignatures,
            Set<ApiSymbolId> allContributedSymbols,
            Map<ApiSymbolId, List<ApiContribution>> matchingContributions) {

        Map<ApiSymbolId, ApiSymbol> result = new LinkedHashMap<>();
        for (Map.Entry<ApiSymbolId, Map<String, ApiSignature>> entry : coreSignatures.entrySet()) {
            ApiSymbolId symbolId = entry.getKey();
            if (allContributedSymbols.contains(symbolId)) {
                List<ApiContribution> contribs = matchingContributions.get(symbolId);
                if (contribs == null || contribs.isEmpty()) {
                    continue;
                }
                List<ApiSignature> envSignatures = new ArrayList<>();
                for (ApiContribution contrib : contribs) {
                    envSignatures.addAll(contrib.signatures());
                }
                result.put(symbolId, new ApiSymbol(symbolId, envSignatures));
            } else {
                result.put(symbolId, new ApiSymbol(symbolId, List.copyOf(entry.getValue().values())));
            }
        }
        return result;
    }

    private static void pruneOrphanedMembers(
            Set<ApiSymbolId> coreSymbolIds,
            Set<ApiSymbolId> allContributedSymbols,
            Map<String, ApiSymbol> globals,
            Map<ApiSymbolId, ApiSymbol> mergedSymbols,
            Map<ApiSymbolId, Map<String, ApiInvoker>> invokerIndex) {

        Set<String> hiddenGlobalOwners = new HashSet<>();
        for (ApiSymbolId symbolId : coreSymbolIds) {
            if ("global".equals(symbolId.kind())
                    && allContributedSymbols.contains(symbolId)
                    && !globals.containsKey(symbolId.qualifiedName())) {
                hiddenGlobalOwners.add(symbolId.qualifiedName());
            }
        }
        if (hiddenGlobalOwners.isEmpty()) {
            return;
        }
        mergedSymbols.keySet().removeIf(symbolId -> isMemberOfAnyOwner(symbolId, hiddenGlobalOwners));
        invokerIndex.keySet().removeIf(symbolId -> isMemberOfAnyOwner(symbolId, hiddenGlobalOwners));
    }

    private static boolean isMemberOfAnyOwner(ApiSymbolId symbolId, Set<String> owners) {
        if (!"member".equals(symbolId.kind())) {
            return false;
        }
        String qualifiedName = symbolId.qualifiedName();
        for (String owner : owners) {
            if (qualifiedName.startsWith(owner + ".")) {
                return true;
            }
        }
        return false;
    }

    private static void validateRawTypeLeaks(Map<ApiSymbolId, ApiSymbol> symbols) {
        for (Map.Entry<ApiSymbolId, ApiSymbol> entry : symbols.entrySet()) {
            ApiSymbolId symbolId = entry.getKey();
            for (ApiSignature sig : entry.getValue().signatures()) {
                if (isRawNativeType(sig.returnType())) {
                    throw new ApiResolutionException("RAW_TYPE_LEAK",
                            "Raw native type leak detected in symbol " + symbolId,
                            Map.of("symbolId", symbolId.value()));
                }
            }
        }
    }

    private static boolean isRawNativeType(ApiTypeRef type) {
        if (type.kind() != ApiTypeRef.Kind.SYMBOL || type.name() == null) {
            return false;
        }
        String name = type.name();
        return name.startsWith("net.minecraft.")
                || name.startsWith("net.neoforged.")
                || name.startsWith("net.minecraftforge.")
                || name.startsWith("graal.graalvm.");
    }

    private static ApiInvoker createInvoker(
            ApiContribution contribution,
            ApiSignature signature,
            EnvironmentKey environmentKey) {
        return (receiver, args) -> {
            ApiCallContext context = new ApiCallContext(environmentKey, contribution.symbolId(), signature);
            return contribution.handler().invoke(context, receiver, args);
        };
    }
}
