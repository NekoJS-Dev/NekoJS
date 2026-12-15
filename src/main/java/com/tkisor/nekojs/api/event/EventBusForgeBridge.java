//? if neoforge {
package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.event.CancellableEventBus;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.IEventBus;
import org.jspecify.annotations.NonNull;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Wires an {@link IEventBus} to an {@link EventBusJS}.
 * <p>
 * When {@code .bind(...)} or {@code .bindTransformed(...)} is called, the {@code EventBusJS}
 * registers itself as an event listener on the EventBus supplied to {@link #create(IEventBus)}
 * when the instance is created. After {@code .bind(...)} there is no need to publish events to
 * the EventBusJS manually.
 *
 * @author ZZZank
 */
public class EventBusForgeBridge {
    public static EventBusForgeBridge create(IEventBus forgeBus) {
        return new EventBusForgeBridge(forgeBus);
    }

    private final IEventBus forgeBus;

    protected EventBusForgeBridge(IEventBus forgeBus) {
        this.forgeBus = Objects.requireNonNull(forgeBus);
    }

    public <E extends Event> EventBusForgeBridge bind(EventBusJS<E, ?> busJS, EventPriority priority, boolean receiveCancelled) {
        var bus = busJS.bus();
        var eventType = bus.eventType();

        Consumer<E> listener;
        if (bus instanceof CancellableEventBus<E> && ICancellableEvent.class.isAssignableFrom(eventType)) {
            // bus cancellable and event cancellable
            listener = new CancellableListener<>(busJS);
        } else {
            listener = new Listener<>(busJS);
        }

        return bindImpl(eventType, listener, priority, receiveCancelled);
    }

    private <E extends Event> EventBusForgeBridge bindImpl(
        Class<E> eventType,
        Consumer<E> listener,
        EventPriority priority,
        boolean receiveCancelled
    ) {
        forgeBus.addListener(priority, receiveCancelled, eventType, listener);
        return this;
    }

    public <E extends Event> EventBusForgeBridge bind(EventBusJS<E, ?> bus) {
        return bind(bus, EventPriority.NORMAL, false);
    }

    /// Requires a cancellable script bus. When a script cancels, `cancelAction` applies
    /// the result to the native event even if it does not implement [ICancellableEvent].
    public <E extends Event> EventBusForgeBridge bindCancellable(EventBusJS<E, ?> busJS, Consumer<E> cancelAction) {
        Objects.requireNonNull(cancelAction, "cancelAction");
        if (!(busJS.bus() instanceof CancellableEventBus)) {
            throw new IllegalArgumentException(
                    "bindCancellable requires a cancellable bus: " + busJS.eventType().getName());
        }
        Consumer<E> listener = event -> {
            if (!busJS.hasListeners()) return;
            if (busJS.post(event)) {
                cancelAction.accept(event);
            }
        };
        return bindImpl(busJS.eventType(), listener, EventPriority.NORMAL, false);
    }

    /// Delivers only events that pass `filter`; rejection does not cancel the native event.
    /// For events fired on both sides, restrict server scripts to logical server events
    /// so the render thread never enters the server Context.
    public <E extends Event> EventBusForgeBridge bind(EventBusJS<E, ?> busJS, Predicate<E> filter) {
        return bind(busJS, filter, EventPriority.NORMAL, false);
    }

    public <E extends Event> EventBusForgeBridge bind(
        EventBusJS<E, ?> busJS,
        Predicate<E> filter,
        EventPriority priority,
        boolean receiveCancelled
    ) {
        Objects.requireNonNull(filter, "filter");
        var bus = busJS.bus();
        boolean cancellable = bus instanceof CancellableEventBus<E> && ICancellableEvent.class.isAssignableFrom(bus.eventType());
        Consumer<E> listener = event -> {
            if (!filter.test(event)) return;
            if (!busJS.hasListeners()) return;
            if (busJS.post(event) && cancellable) {
                ((ICancellableEvent) event).setCanceled(true);
            }
        };
        return bindImpl(bus.eventType(), listener, priority, receiveCancelled);
    }

    public <E, E_FORGE extends Event> EventBusForgeBridge bindTransformed(
        EventBusJS<E, ?> busJS,
        Function<E_FORGE, E> transformer,
        Class<E_FORGE> eventType,
        EventPriority priority,
        boolean receiveCancelled
    ) {
        Objects.requireNonNull(busJS, "EventBusJS<E, ?> busJS == null");
        Objects.requireNonNull(transformer, "Function<E_FORGE, E> transformer == null");
        var bus = busJS.bus();

        Consumer<E_FORGE> listener;
        if (bus instanceof CancellableEventBus<E> && ICancellableEvent.class.isAssignableFrom(eventType)) {
            listener = new CancellableTransformedListener<>(busJS, transformer, eventType);
        } else {
            listener = new TransformedListener<>(busJS, transformer, eventType);
        }

        return bindImpl(eventType, listener, priority, receiveCancelled);
    }

    public <E, E_FORGE extends Event> EventBusForgeBridge bindTransformed(
        EventBusJS<E, ?> bus,
        Function<E_FORGE, E> transformer,
        Class<E_FORGE> eventType
    ) {
        return bindTransformed(bus, transformer, eventType, EventPriority.NORMAL, false);
    }

    private record CancellableListener<E extends Event>(EventBusJS<E, ?> busJS) implements Consumer<E> {

        @Override
        public void accept(E event) {
            if (!busJS.hasListeners()) return;
            if (busJS.post(event)) {
                ((ICancellableEvent) event).setCanceled(true);
            }
        }

        @Override
        public @NonNull String toString() {
            return String.format("CancellableListener(%s)", busJS.bus().eventType().getName());
        }
    }

    private record Listener<E extends Event>(EventBusJS<E, ?> busJS) implements Consumer<E> {

        @Override
        public void accept(E event) {
            if (!busJS.hasListeners()) return;
            busJS.post(event);
        }

        @Override
        public @NonNull String toString() {
            return String.format("Listener(%s)", busJS.bus().eventType().getName());
        }
    }

    private record CancellableTransformedListener<E, E_FORGE extends Event>(
        EventBusJS<E, ?> busJS,
        Function<E_FORGE, E> transformer,
        Class<E_FORGE> eventType
    ) implements Consumer<E_FORGE> {

        @Override
        public void accept(E_FORGE e) {
            if (!busJS.hasListeners()) return;
            if (busJS.post(transformer.apply(e))) {
                ((ICancellableEvent) e).setCanceled(true);
            }
        }

        @Override
        public @NonNull String toString() {
            return String.format("CancellableListener(%s->%s)", busJS.bus().eventType().getName(), eventType.getName());
        }
    }

    private record TransformedListener<E, E_FORGE extends Event>(
        EventBusJS<E, ?> busJS,
        Function<E_FORGE, E> transformer,
        Class<E_FORGE> eventType
    ) implements Consumer<E_FORGE> {

        @Override
        public void accept(E_FORGE e) {
            if (!busJS.hasListeners()) return;
            busJS.post(transformer.apply(e));
        }

        @Override
        public @NonNull String toString() {
            return String.format("Listener(%s->%s)", busJS.bus().eventType().getName(), eventType.getName());
        }
    }
}
//?}
