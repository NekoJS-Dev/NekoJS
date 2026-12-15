package com.tkisor.nekojs.eventbus;

import com.tkisor.nekojs.api.event.EventListenerToken;

import java.util.Objects;

/// @param key dispatch key, or `null` for a bus without dispatch. The token holds a strong
///            reference so unregistering can still locate the listener's child bus.
/// @author ZZZank
public record EventListenerTokenImpl<EVENT, LISTENER>(
    Class<EVENT> eventType,
    byte priority,
    LISTENER listener,
    Object key
) implements EventListenerToken<EVENT>, Comparable<EventListenerTokenImpl<EVENT, LISTENER>> {

    public EventListenerTokenImpl {
        Objects.requireNonNull(eventType, "eventType == null");
        Objects.requireNonNull(listener, "listener == null");
    }

    @Override
    public boolean equals(Object obj) {
        return this == obj;
    }

    @Override
    public int compareTo(EventListenerTokenImpl<EVENT, LISTENER> o) {
        // high priority -> invoke earlier -> smaller index in list
        return -Byte.compare(this.priority, o.priority);
    }
}
