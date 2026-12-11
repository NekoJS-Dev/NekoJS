package com.tkisor.nekojs.api.stage;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventPublication;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Built-in portable event group exposing stage customization, declarative stage gates, and
 * server/client stage lifecycle notifications across both {@code nekojs:event/versioned} and
 * {@code nekojs:event/stable}.
 */
public final class StageEvents {
    public static final EventGroup GROUP = EventGroup.of("StageEvents");

    public static final EventBusJS<StageCustomizeEvent, Void> CUSTOMIZE =
            GROUP.server("customize", StageCustomizeEvent.class, api -> {
                api.versioned();
                api.stable().view(StageCustomizeEvent.class, Function.identity()).scriptTypes(ScriptType.SERVER);
            });

    public static final EventBusJS<StableStageGatesEvent, Void> GATES =
            GROUP.server("gates", StableStageGatesEvent.class, api -> {
                api.versioned();
                api.stable().view(StableStageGatesEvent.class, Function.identity()).scriptTypes(ScriptType.SERVER);
            });

    public static final EventBusJS<StableStageChangeEvent, String> ADDED =
            changeEvent("added", ScriptType.SERVER);

    public static final EventBusJS<StableStageChangeEvent, String> REMOVED =
            changeEvent("removed", ScriptType.SERVER);

    public static final EventBusJS<StableStageChangeEvent, String> EXPIRED =
            changeEvent("expired", ScriptType.SERVER);

    public static final EventBusJS<StableStageChangeEvent, String> CLIENT_ADDED =
            changeEvent("clientAdded", ScriptType.CLIENT);

    public static final EventBusJS<StableStageChangeEvent, String> CLIENT_REMOVED =
            changeEvent("clientRemoved", ScriptType.CLIENT);

    private StageEvents() {
    }

    private static EventBusJS<StableStageChangeEvent, String> changeEvent(String name, ScriptType scriptType) {
        DispatchKey<StableStageChangeEvent, String> key =
                DispatchKey.of(String.class, StableStageChangeEvent::getStage);
        Consumer<EventPublication<StableStageChangeEvent>> configure = api -> {
            api.versioned();
            api.stable()
                    .view(StableStageChangeEvent.class, Function.identity())
                    .selector(String.class, Function.identity())
                    .scriptTypes(scriptType);
        };
        return scriptType == ScriptType.CLIENT
                ? GROUP.client(name, StableStageChangeEvent.class, key, configure)
                : GROUP.server(name, StableStageChangeEvent.class, key, configure);
    }
}
