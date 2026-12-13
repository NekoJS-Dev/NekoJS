package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.eventbus.CommonPriority;
import graal.graalvm.polyglot.Value;
import org.jetbrains.annotations.ApiStatus;

import java.util.Locale;

/// Parses the priority, dispatch key, and callback arguments shared by source buses and module views.
@ApiStatus.Internal
public record EventSubscriptionArguments(byte priority, Value listener, Value key, int listenerIndex) {
    public static EventSubscriptionArguments parse(Value[] args, boolean dispatchable) {
        if (args.length == 0) {
            throw new IllegalArgumentException("EventBus requires at least one arg");
        }
        Byte priority = parsePriority(args[0]);
        if (args.length == 1 && priority != null) {
            throw new IllegalArgumentException("EventBus requires a listener after priority");
        }
        int offset = priorityArgOffset(priority, args.length, dispatchable);
        boolean keyed = dispatchable && args.length - offset > 1;
        int listenerIndex = offset + (keyed ? 1 : 0);
        Value listener = args[listenerIndex];
        if (listener == null || !listener.canExecute()) {
            throw new IllegalArgumentException("[NEKO-4057] Event subscription requires a callable callback");
        }
        return new EventSubscriptionArguments(offset == 0 ? CommonPriority.NORMAL : priority,
                listener, keyed ? args[offset] : null, listenerIndex);
    }

    /// A priority-named dispatch key stays a key unless key and listener arguments both follow it.
    public static int priorityArgOffset(Value[] args, boolean dispatchable) {
        return args.length == 0 ? 0 : priorityArgOffset(parsePriority(args[0]), args.length, dispatchable);
    }

    private static int priorityArgOffset(Byte priority, int argumentCount, boolean dispatchable) {
        return priority != null && (!dispatchable || argumentCount >= 3) ? 1 : 0;
    }

    private static Byte parsePriority(Value value) {
        if (value == null || !value.isString()) return null;
        return switch (value.asString().trim().toUpperCase(Locale.ROOT)) {
            case "HIGHEST" -> CommonPriority.HIGHEST;
            case "HIGH" -> CommonPriority.HIGH;
            case "NORMAL" -> CommonPriority.NORMAL;
            case "LOW" -> CommonPriority.LOW;
            case "LOWEST" -> CommonPriority.LOWEST;
            default -> null;
        };
    }
}
