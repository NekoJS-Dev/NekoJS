package com.tkisor.nekojs.wrapper.event.level;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.server.level.ServerLevel;

/// `LevelEvents.saved` reports a completed server level save.
/// It exposes only the level and cannot be cancelled.
@Doc("Fired when a server level is saved (LevelEvents.saved).")
@Getter
public class LevelSavedEventJS extends LevelEventJS {

    public LevelSavedEventJS(ServerLevel level) {
        super(level);
    }
}
