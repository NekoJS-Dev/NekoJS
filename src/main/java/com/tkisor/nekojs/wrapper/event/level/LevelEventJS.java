package com.tkisor.nekojs.wrapper.event.level;

import lombok.Getter;
import net.minecraft.server.level.ServerLevel;

/// Server-level payload for `loaded`, `unloaded`, `tickPre` and `tickPost`.
public class LevelEventJS {

    @Getter
    private final ServerLevel level;

    public LevelEventJS(ServerLevel level) {
        this.level = level;
    }
}
