package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.eventbus.dispatch.DispatchCancellableEventBusImpl;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/// A [DispatchEventBus] whose keyed listeners can cancel an event. A [Predicate]
/// cancels by returning `true`; a `Consumer` never cancels.
///
/// If Java cannot resolve the lambda overload, make the listener type explicit:
/// - `listen(key, (Consumer<E>) event -> log(event))`
/// - `listen(key, (Predicate<E>) event -> shouldCancel(event))`
///
/// JavaScript listeners do not need these Java casts.
///
/// @author ZZZank
public interface DispatchCancellableEventBus<E, K> extends CancellableEventBus<E>, DispatchEventBus<E, K> {

    static <E, K> DispatchCancellableEventBus<E, K> create(
        Class<E> eventType,
        DispatchKey<E, K> dispatchKey
    ) {
        return new DispatchCancellableEventBusImpl<>(eventType, dispatchKey, new ConcurrentHashMap<>());
    }

    @SuppressWarnings("overloads")
    EventListenerToken<E> listen(K key, byte priority, Predicate<E> listener);

    @SuppressWarnings("overloads")
    EventListenerToken<E> listen(K key, Predicate<E> listener);

    // Self-type narrowing: E_ extends E and K_ extends K. The runtime type does not change; this only
    // casts away the erasure
    @SuppressWarnings("unchecked")
    @Override
    default <E_ extends E, K_ extends K> DispatchCancellableEventBus<E_, K_> castDispatch() {
        return (DispatchCancellableEventBus<E_, K_>) this;
    }
}
