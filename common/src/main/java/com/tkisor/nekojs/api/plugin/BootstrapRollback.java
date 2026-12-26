package com.tkisor.nekojs.api.plugin;

import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/// Tracks publications made by the thread assembling a runtime. A failed attempt restores
/// the previous bindings in reverse order, including the initially unbound state.
@ApiStatus.Internal
public final class BootstrapRollback {
    private static final ThreadLocal<List<Runnable>> PENDING = new ThreadLocal<>();

    private BootstrapRollback() {}

    public static void onFailure(Runnable restore) {
        var actions = PENDING.get();
        if (actions != null) actions.add(restore);
    }

    public static <T> T run(Supplier<T> assemble) {
        var previous = PENDING.get();
        var actions = new ArrayList<Runnable>();
        PENDING.set(actions);
        try {
            return assemble.get();
        } catch (RuntimeException | Error failure) {
            PENDING.remove();
            for (var restore : actions.reversed()) {
                try {
                    restore.run();
                } catch (RuntimeException | Error cleanup) {
                    if (cleanup != failure) failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        } finally {
            if (previous == null) PENDING.remove();
            else PENDING.set(previous);
        }
    }
}
