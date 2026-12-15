package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.ScriptType;

/// Registers events posted by server or client scripts, not native platform callbacks.
/// The source script ID identifies which registrations to remove on reload.
public interface ScriptEventRegistrar {
    /**
     * Registers a custom script event.
     *
     * @param targetType     script type the event is for (SERVER or CLIENT)
     * @param groupName      event group name, the access prefix on the script side, such as {@code "MyEvents"}
     * @param eventName      event name, the access name inside the group
     * @param sourceScriptId id of the script that registered the event; reload cleans up by this id
     */
    void register(ScriptType targetType, String groupName, String eventName, String sourceScriptId);
}
