package com.tkisor.nekojs.eventbus.dispatch;

import com.tkisor.nekojs.eventbus.CommonPriority;
import com.tkisor.nekojs.api.event.EventListenerToken;
import com.tkisor.nekojs.api.event.DispatchCancellableEventBus;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.eventbus.CancellableEventBusImpl;

import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.jetbrains.annotations.ApiStatus;

/// A [DispatchCancellableEventBus] with keyed and unkeyed listeners.
/// `Consumer` listeners never cancel; a [Predicate] cancels by returning `true`.
/// If Java cannot resolve a lambda between the two overloads, specify its type:
/// `listen(key, (Predicate<E>) event -> shouldCancel(event))`.
///
/// @author ZZZank
public final class DispatchCancellableEventBusImpl<E, K> extends DispatchEventBusBase<E, K, CancellableEventBusImpl<E>>
    implements DispatchCancellableEventBus<E, K> {

    public DispatchCancellableEventBusImpl(
        Class<E> eventType,
        DispatchKey<E, K> dispatchKey,
        Map<K, CancellableEventBusImpl<E>> dispatched
    ) {
        super(eventType, dispatchKey, dispatched);
    }

    @ApiStatus.Internal
    public boolean postSelected(E event, K key, Set<EventListenerToken<E>> selected) {
        if (mainBus.postSelected(event, selected)) return true;
        var keyedBus = key == null ? null : dispatched.get(key);
        return keyedBus != null && keyedBus.postSelected(event, selected);
    }

    @ApiStatus.Internal
    public void postIgnoringCancellation(E event, K key) {
        mainBus.postWithCancellationFrom(event, Set.of());
        var keyedBus = key == null ? null : dispatched.get(key);
        if (keyedBus != null) keyedBus.postWithCancellationFrom(event, Set.of());
    }

    @Override
    protected CancellableEventBusImpl<E> createBus(Class<E> eventType, K key) {
        return new CancellableEventBusImpl<>(eventType, key);
    }

    @SuppressWarnings("overloads")
    @Override
    public EventListenerToken<E> listen(K key, byte priority, Predicate<E> listener) {
        if (key == null) {
            return mainBus.listen(priority, listener);
        }
        @SuppressWarnings("unchecked")
        var holder = (EventListenerToken<E>[]) new EventListenerToken<?>[1];
        this.dispatched.compute(key, (k, bus) -> {
            if (bus == null) {
                bus = this.createBus(this.eventType(), k);
            }
            holder[0] = bus.listen(priority, listener);
            return bus;
        });
        return holder[0];
    }

    @SuppressWarnings("overloads")
    @Override
    public EventListenerToken<E> listen(K key, Predicate<E> listener) {
        return listen(key, CommonPriority.NORMAL, listener);
    }

    @SuppressWarnings("overloads")
    @Override
    public EventListenerToken<E> listen(byte priority, Predicate<E> listener) {
        return listen(null, priority, listener);
    }

    @SuppressWarnings("overloads")
    @Override
    public EventListenerToken<E> listen(Predicate<E> listener) {
        return listen(null, CommonPriority.NORMAL, listener);
    }
}
