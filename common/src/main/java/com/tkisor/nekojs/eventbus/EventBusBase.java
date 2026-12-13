package com.tkisor.nekojs.eventbus;

import com.tkisor.nekojs.eventbus.CommonPriority;
import com.tkisor.nekojs.api.event.EventListenerToken;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * @author ZZZank
 */
public abstract class EventBusBase<EVENT, LISTENER> {
    private final Class<EVENT> eventType;
    /// The reload thread calls [#listen] and [#unregister] while the game thread
    /// iterates over subscriptions.
    private final List<EventListenerTokenImpl<EVENT, LISTENER>> tokens;
    private final Object key;
    private volatile LISTENER built;

    protected EventBusBase(Class<EVENT> eventType, Object key) {
        this.eventType = Objects.requireNonNull(eventType);
        this.key = key;
        this.tokens = new CopyOnWriteArrayList<>();
    }

    public final Class<EVENT> eventType() {
        return eventType;
    }

    public final boolean isEmpty() {
        return tokens.isEmpty();
    }

    public final EventListenerToken<EVENT> listen(LISTENER listener) {
        return listen(CommonPriority.NORMAL, listener);
    }

    public final EventListenerToken<EVENT> listen(byte priority, LISTENER listener) {
        // The token must retain its key so unregister can find the correct child bus.
        var token = new EventListenerTokenImpl<>(eventType, priority, listener, key);
        tokens.add(token);
        // Serialize invalidation with compilation so a rebuild cannot overwrite it.
        synchronized (this) {
            built = null;
        }
        return token;
    }

    public final boolean unregister(EventListenerToken<EVENT> token) {
        var changed = token instanceof EventListenerTokenImpl<?, ?> && this.tokens.remove(token);
        if (changed) {
            synchronized (this) {
                built = null;
            }
        }
        return changed;
    }

    protected final Stream<LISTENER> orderedListeners(Predicate<EventListenerToken<EVENT>> filter) {
        return tokens.stream().filter(filter).sorted().map(EventListenerTokenImpl::listener);
    }

    protected final Stream<EventListenerTokenImpl<EVENT, LISTENER>> orderedTokens() {
        return tokens.stream().sorted();
    }

    protected final LISTENER getBuilt(Function<Stream<LISTENER>, LISTENER> listenerCompiler) {
        // Return the local snapshot: a concurrent subscription change can clear built after unlock.
        LISTENER snapshot = built;
        if (snapshot == null) {
            synchronized (this) {
                snapshot = built;
                if (snapshot == null) {
                    // Sort a snapshot without reordering the live subscriptions.
                    var sorted = new ArrayList<>(tokens);
                    sorted.sort(null);
                    snapshot = listenerCompiler.apply(sorted.stream().map(EventListenerTokenImpl::listener));
                    built = snapshot;
                }
            }
        }
        return snapshot;
    }
}
