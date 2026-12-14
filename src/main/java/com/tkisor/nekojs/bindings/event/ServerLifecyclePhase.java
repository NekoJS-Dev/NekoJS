package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventPublication;
import com.tkisor.nekojs.api.event.StableServerLifecycleEvent;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import org.jetbrains.annotations.ApiStatus;

/// Pairs each script event with its stable stage. Loaders choose the delivery point.
@ApiStatus.Internal
public enum ServerLifecyclePhase {
    ABOUT_TO_START("aboutToStart", "about_to_start"),
    STARTING("starting"),
    STARTED("started"),
    STOPPING("stopping"),
    STOPPED("stopped");

    public final String eventName;
    private final String stage;

    ServerLifecyclePhase(String eventName) {
        this(eventName, eventName);
    }

    ServerLifecyclePhase(String eventName, String stage) {
        this.eventName = eventName;
        this.stage = stage;
    }

    public <E> void publishStable(EventPublication<E> api, Predicate<E> deliver,
                                  BiFunction<String, E, StableServerLifecycleEvent> snapshot) {
        api.stable().when(deliver)
                .view(StableServerLifecycleEvent.class, event -> snapshot.apply(stage, event))
                .scriptTypes(ScriptType.SERVER);
    }
}
