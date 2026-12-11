package com.tkisor.nekojs.api.stage;

import java.util.Locale;

/// Package-private validation and handle resolution helpers shared by stage event payloads and tick contexts.
final class StageEventSupport {
    private StageEventSupport() {
    }

    static String requireEventScope(String scope, String ownerLabel) {
        if (scope == null || scope.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4071] " + ownerLabel + " scope cannot be null or blank");
        }
        String normalized = scope.trim().toLowerCase(Locale.ROOT);
        if (!"player".equals(normalized) && !"server".equals(normalized)) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] " + ownerLabel + " scope must be 'player' or 'server', got: " + scope);
        }
        return normalized;
    }

    static String requireStage(String stage) {
        if (stage == null || stage.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4070] Stage identifier cannot be null or blank");
        }
        return stage.trim();
    }

    static StageHandle resolveStages(String scope, String playerUuid, String playerName) {
        if ("server".equals(scope)) {
            return StageHandleResolver.resolveServer();
        }
        if (playerUuid.isEmpty()) {
            return StageHandle.EMPTY;
        }
        return StageHandleResolver.resolvePlayer(StagePlayerRef.of(playerUuid, playerName));
    }
}
