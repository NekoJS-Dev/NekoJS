package com.tkisor.nekojs.api.event;

import java.util.function.ToIntFunction;

/// Platform callback used by [StableCommandRegistrationEvent] to install literal commands onto a live dispatcher.
@FunctionalInterface
public interface StableCommandRegistrar {
    /// Installs a literal command with the given permission level and execution handler.
    void register(String name, int permissionLevel, ToIntFunction<StableCommandContext> handler);
}
