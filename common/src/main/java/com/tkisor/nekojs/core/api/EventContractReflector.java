package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.ContractEvent;
import com.tkisor.nekojs.api.event.DispatchEventBus;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/// Derives [ContractEvent] values by reflection from the runtime [EventGroup] set.
///
/// Every [EventBusJS] carries event metadata (group, name, tier, dispatch, cancellability), and
/// payload fields come from the public zero-arg getters of `bus.eventType()`.
public final class EventContractReflector {

    private EventContractReflector() {
    }

    /// Reflects the event groups into a list of [ContractEvent] values.
    ///
    /// @param eventGroups event groups registered at runtime, from `IPluginRuntime.eventGroups()`
    /// @return one [ContractEvent] per bus in each event group
    public static List<ContractEvent> extractEvents(Collection<EventGroup> eventGroups) {
        List<ContractEvent> result = new ArrayList<>();
        if (eventGroups == null) return result;
        for (EventGroup group : eventGroups) {
            for (var entry : group.viewBuses().entrySet()) {
                String eventName = entry.getKey();
                var holder = entry.getValue();
                // Take the bus of any ScriptType; the bus instance is the same for every ScriptType
                EventBusJS<?, ?> bus = null;
                for (ScriptType st : ScriptType.values()) {
                    bus = holder.getBus(st);
                    if (bus != null) break;
                }
                if (bus == null) continue;

                result.add(buildEvent(group.name(), eventName, bus.scriptType(), bus));
            }
        }
        return result;
    }

    private static ContractEvent buildEvent(
            String groupName, String eventName, ScriptType scriptType, EventBusJS<?, ?> bus) {

        ContractEvent.EventTier tier = switch (scriptType) {
            case STARTUP -> ContractEvent.EventTier.STARTUP;
            case SERVER -> ContractEvent.EventTier.SERVER;
            case CLIENT -> ContractEvent.EventTier.CLIENT;
            default -> ContractEvent.EventTier.SERVER;
        };

        ContractEvent.Dispatch dispatch = bus.canDispatch()
                ? ContractEvent.Dispatch.BY_ID
                : ContractEvent.Dispatch.PLAIN;

        String dispatchKeyType = null;
        if (bus.canDispatch() && bus.bus() instanceof DispatchEventBus<?, ?>) {
            // The registration key on the script side is always a string id, converted by JSTypeAdapter
            dispatchKeyType = "string";
        }

        Boolean cancellable = bus.canCancel();
        List<ContractEvent.ContractEventField> payload = reflectPayload(bus.eventType());

        return new ContractEvent(
                groupName, eventName, tier, dispatch, dispatchKeyType, cancellable, payload, null);
    }

    /// Reflects the public zero-arg getters of an event class into payload fields.
    ///
    /// Every reflected field is marked [ContractEvent.FieldKind#NATIVE] because its value is a
    /// platform object. Getter prefixes (`getXxx`/`isXxx`) are converted to script property names.
    private static List<ContractEvent.ContractEventField> reflectPayload(Class<?> eventType) {
        List<ContractEvent.ContractEventField> fields = new ArrayList<>();
        for (Method method : eventType.getMethods()) {
            if (method.getDeclaringClass() == Object.class) continue;
            if (method.getParameterCount() != 0) continue;
            if (method.getReturnType() == void.class) continue;
            if (method.isBridge() || method.isSynthetic()) continue;
            String name = method.getName();
            // Skip neko$ methods: they are added by mixins and are not native event fields
            if (name.startsWith("neko$")) continue;
            if (name.startsWith("get") && name.length() > 3) {
                String field = Character.toLowerCase(name.charAt(3)) + name.substring(4);
                fields.add(new ContractEvent.ContractEventField(field, ContractEvent.FieldKind.NATIVE, null, null));
            } else if (name.startsWith("is") && name.length() > 2) {
                String field = Character.toLowerCase(name.charAt(2)) + name.substring(3);
                fields.add(new ContractEvent.ContractEventField(field, ContractEvent.FieldKind.NATIVE, null, null));
            }
        }
        return fields;
    }
}
