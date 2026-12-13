package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.ScriptType;

public record ScriptEventDefinition(
        String groupName,
        String eventName,
        ScriptType targetType,
        String sourceScriptId,
        EventBusJS<?, ?> bus,
        Runnable unregisterer
) {
    public boolean canApplyOn(ScriptType type) {
        return targetType.test(type);
    }

    /// Clears this event's listeners across all script types, regardless of `type`.
    /// Tokens belong to the registering script's type, which may differ from the event target.
    /// Use [#clearListeners(ScriptType, String)] to clear one script only.
    public void clearListeners(ScriptType type) {
        for (ScriptType t : ScriptType.all()) {
            bus.clearTokens(t);
        }
    }

    public void clearListeners(ScriptType type, String scriptId) {
        bus.clearTokens(type, scriptId);
    }

    public void clearListenersByPrefix(ScriptType type, String scriptIdPrefix) {
        bus.clearTokensByPrefix(type, scriptIdPrefix);
    }

    public void unregister() {
        unregisterer.run();
        for (ScriptType type : ScriptType.all()) {
            bus.clearTokens(type);
        }
    }
}
