package com.tkisor.nekojs.eventbus.dispatch;

import com.tkisor.nekojs.eventbus.CommonPriority;
import com.tkisor.nekojs.api.event.EventBus;
import com.tkisor.nekojs.api.event.EventListenerToken;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.eventbus.EventBusBase;
import com.tkisor.nekojs.eventbus.EventListenerTokenImpl;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.jetbrains.annotations.ApiStatus;

/**
 * @author ZZZank
 */
abstract class DispatchEventBusBase<EVENT, KEY, BUS extends EventBusBase<EVENT, ?> & EventBus<EVENT>> {
    private final DispatchKey<EVENT, KEY> dispatchKey;
    protected final BUS mainBus;
    protected final Map<KEY, BUS> dispatched;

    protected DispatchEventBusBase(
        Class<EVENT> eventType,
        DispatchKey<EVENT, KEY> dispatchKey,
        Map<KEY, BUS> dispatched
    ) {
        this.dispatchKey = Objects.requireNonNull(dispatchKey);
        this.mainBus = createBus(eventType, null);
        this.dispatched = Objects.requireNonNull(dispatched);
    }

    public final Class<EVENT> eventType() {
        return mainBus.eventType();
    }

    public final DispatchKey<EVENT, KEY> dispatchKey() {
        return dispatchKey;
    }

    @ApiStatus.Internal
    public final boolean isEmpty() {
        return mainBus.isEmpty() && dispatched.isEmpty();
    }

    public final Set<KEY> registeredKeys() {
        return Set.copyOf(dispatched.keySet());
    }

    protected abstract BUS createBus(Class<EVENT> eventType, KEY key);

    public final EventListenerToken<EVENT> listen(KEY key, byte priority, Consumer<EVENT> listener) {
        if (key == null) {
            return mainBus.listen(priority, listener);
        }
        @SuppressWarnings("unchecked")
        var holder = (EventListenerToken<EVENT>[]) new EventListenerToken<?>[1];
        this.dispatched.compute(key, (k, bus) -> {
            if (bus == null) {
                bus = createBus(this.eventType(), k);
            }
            holder[0] = bus.listen(priority, listener);
            return bus;
        });
        return holder[0];
    }

    public final EventListenerToken<EVENT> listen(KEY key, Consumer<EVENT> listener) {
        return listen(key, CommonPriority.NORMAL, listener);
    }

    public final EventListenerToken<EVENT> listen(Consumer<EVENT> listener) {
        return listen(null, CommonPriority.NORMAL, listener);
    }

    public final EventListenerToken<EVENT> listen(byte priority, Consumer<EVENT> listener) {
        return listen(null, priority, listener);
    }

    public final boolean unregister(EventListenerToken<EVENT> token) {
        if (token == null) {
            return false;
        }
        var impl = (EventListenerTokenImpl<EVENT, ?>) token;
        Object tokenKey = impl.key();
        if (tokenKey == null) {
            return mainBus.unregister(impl);
        }

        @SuppressWarnings("unchecked")
        var key = (KEY) tokenKey;

        var removed = new boolean[1];
        this.dispatched.computeIfPresent(key, (k, bus) -> {
            if (bus.unregister(token)) {
                removed[0] = true;
                return bus.isEmpty() ? null : bus;
            }
            return bus;
        });
        return removed[0];
    }

    /// Runs unkeyed listeners first. If none cancels the event and the key is non-null,
    /// runs the listeners registered for that key.
    ///
    /// @return `true` if a listener cancelled the event; always `false` for non-cancellable buses
    public final boolean post(EVENT event, KEY key) {
        if (mainBus.post(event)) {
            return true;
        }

        if (key != null) {
            var dispatchedBus = this.dispatched.get(key);
            return dispatchedBus != null && dispatchedBus.post(event);
        }

        return false;
    }

    /// Derives the key from the event for [#post(Object, Object)].
    /// Skips key extraction when there are no keyed listeners.
    public final boolean post(EVENT event) {
        if (this.dispatched.isEmpty()) {
            return mainBus.post(event);
        }
        return post(event, this.dispatchKey.eventToKey(event));
    }
}
