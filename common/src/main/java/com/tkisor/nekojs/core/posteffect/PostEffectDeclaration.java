package com.tkisor.nekojs.core.posteffect;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/// Describes an installation or retirement for the next post-effect generation.
/// Collection does not change the live renderer.
///
/// @param kind whether to install or retire the effect
/// @param id nonblank effect ID (`namespace:path`)
/// @param chainJson post-chain JSON for [Kind#INSTALL]; `null` for [Kind#RETIRE]
/// @param fragmentShaders fragment shader IDs mapped to GLSL source
/// @param vertexShaders vertex shader IDs mapped to GLSL source
public record PostEffectDeclaration(Kind kind, String id, String chainJson,
                                    Map<String, String> fragmentShaders,
                                    Map<String, String> vertexShaders) {

    /** Declaration kind: install a definition or retire one that is no longer declared. */
    public enum Kind {
        INSTALL,
        RETIRE
    }

    public PostEffectDeclaration {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("post-effect declaration id must not be blank");
        }
        fragmentShaders = fragmentShaders == null ? Map.of() : Map.copyOf(fragmentShaders);
        vertexShaders = vertexShaders == null ? Map.of() : Map.copyOf(vertexShaders);
    }

    /** Install declaration. */
    public static PostEffectDeclaration install(String id, String chainJson,
                                                Map<String, String> fragmentShaders,
                                                Map<String, String> vertexShaders) {
        return new PostEffectDeclaration(Kind.INSTALL, id, chainJson, fragmentShaders, vertexShaders);
    }

    /** Retire declaration (the id is no longer declared by the current generation). */
    public static PostEffectDeclaration retire(String id) {
        return new PostEffectDeclaration(Kind.RETIRE, id, null, Map.of(), Map.of());
    }

    /**
     * Canonical text used for the plan fingerprint and for parity assertions: shader maps
     * are sorted by id, so two declarations that differ only in map iteration order are
     * the same declaration. The algorithm is intentionally a diagnostic/parity format,
     * not a persisted one.
     */
    public String canonicalForm() {
        StringBuilder sb = new StringBuilder("post-effect[v1]:").append(kind).append('|').append(id);
        if (chainJson != null) {
            sb.append("|json=").append(chainJson);
        }
        // TreeMap: same shader set in a different iteration order is the same declaration
        new TreeMap<>(fragmentShaders).forEach((key, value) ->
                sb.append("|f:").append(key).append('=').append(value));
        new TreeMap<>(vertexShaders).forEach((key, value) ->
                sb.append("|v:").append(key).append('=').append(value));
        return sb.toString();
    }
}
