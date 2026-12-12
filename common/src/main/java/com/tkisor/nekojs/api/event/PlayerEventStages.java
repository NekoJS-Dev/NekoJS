package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.stage.StageHandle;
import com.tkisor.nekojs.api.stage.StageHandleResolver;
import com.tkisor.nekojs.api.stage.StagePlayerRef;

final class PlayerEventStages {
    private PlayerEventStages() {}

    static StageHandle resolve(String playerUuid, String playerName) {
        if (playerUuid.isBlank()) {
            return StageHandle.EMPTY;
        }
        return StageHandleResolver.resolvePlayer(StagePlayerRef.of(playerUuid, playerName));
    }
}
