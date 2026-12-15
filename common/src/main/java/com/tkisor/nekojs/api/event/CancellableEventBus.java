package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.eventbus.CancellableEventBusImpl;

import java.util.function.Predicate;

/// An [EventBus] that stops dispatch when a [Predicate] returns `true`.
/// Inherited `Consumer` listeners cannot cancel the event.
///
/// If a Java lambda matches both `listen` overloads, select the cancelling one explicitly:
/// `listen((Predicate<E>) event -> shouldCancel(event))`.
///
/// @author ZZZank
public interface CancellableEventBus<E> extends EventBus<E> {

    static <E> CancellableEventBus<E> create(Class<E> eventType) {
        return new CancellableEventBusImpl<>(eventType, null);
    }

    @SuppressWarnings("overloads")
    EventListenerToken<E> listen(Predicate<E> listener);

    @SuppressWarnings("overloads")
    EventListenerToken<E> listen(byte priority, Predicate<E> listener);

    /// @return `true` if a listener cancelled the event
    @Override
    boolean post(E event);

    // Narrow the event type without creating a new bus.
    @SuppressWarnings("unchecked")
    @Override
    default <E_ extends E> CancellableEventBus<E_> cast() {
        return (CancellableEventBus<E_>) this;
    }
}
