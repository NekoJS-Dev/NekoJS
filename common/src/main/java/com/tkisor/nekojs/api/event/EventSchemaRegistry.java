package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.ScriptType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class EventSchemaRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger("nekojs.event-schema");
    private static final Map<String, Map<String, Class<?>>> SCHEMA = new ConcurrentHashMap<>();

    private EventSchemaRegistry() {}

    public static void registerGroup(EventGroup group) {
        Map<String, Class<?>> events = new HashMap<>();
        group.viewBuses().forEach((eventName, busHolder) -> {
            try {
                EventBusJS<?, ?> bus = busHolder.getBus(ScriptType.STARTUP);
                if (bus != null) events.put(eventName, bus.eventType());
            } catch (Throwable t) {
                events.put(eventName, Object.class);
                // Preflight cannot check callback members against Object.
                LOGGER.warn(
                        "Failed to resolve event type for {}.{}; falling back to Object (callback member checks will be skipped)",
                        group.name(), eventName, t);
            }
        });
        // Merge same-name groups just as the event registry does.
        SCHEMA.compute(group.name(), (name, existing) -> {
            Map<String, Class<?>> merged = existing == null ? new HashMap<>(events) : new HashMap<>(existing);
            merged.putAll(events);
            return Map.copyOf(merged);
        });
    }

    public static Class<?> resolve(String groupName, String eventName) {
        Map<String, Class<?>> events = SCHEMA.get(groupName);
        return events != null ? events.get(eventName) : null;
    }

    public static boolean isKnownGroup(String groupName) {
        return SCHEMA.containsKey(groupName);
    }
}
