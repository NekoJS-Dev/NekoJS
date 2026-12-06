package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;

import java.util.Objects;
import java.util.function.ToIntFunction;

/// Portable snapshot and registration handle for a command registration event.
@Doc("Portable command registration event exposing the environment and cross-platform command registration.")
public final class StableCommandRegistrationEvent {
    private final String environment;
    private final StableCommandRegistrar registrar;

    /// Creates a detached command registration event snapshot without a live command registrar.
    ///
    /// @param environment command selection environment name; null is normalized to an empty string
    @Doc("Creates a detached command registration event snapshot.")
    @Param(name = "environment", value = "command selection environment name; null is normalized to an empty string")
    public StableCommandRegistrationEvent(String environment) {
        this(environment, null);
    }

    /// Creates a command registration event snapshot backed by a live platform registrar.
    ///
    /// @param environment command selection environment name; null is normalized to an empty string
    /// @param registrar live command registrar, or null for a detached snapshot
    @Doc("Creates a command registration event snapshot backed by a live command registrar.")
    @Param(name = "environment", value = "command selection environment name; null is normalized to an empty string")
    @Param(name = "registrar", value = "live platform command registrar, or null for a detached snapshot")
    public StableCommandRegistrationEvent(String environment, StableCommandRegistrar registrar) {
        this.environment = Objects.requireNonNullElse(environment, "");
        this.registrar = registrar;
    }

    /// Returns the command registration environment name.
    ///
    /// @return non-null command environment name
    @Doc("Returns the command registration environment name.")
    @Return("non-null command environment name")
    public String getEnvironment() {
        return environment;
    }

    /// Registers a literal command accessible to all sources (permission level `0`).
    @Doc("Registers a literal command accessible to all sources (permission level 0).")
    @Param(name = "name", value = "non-blank literal command name without a leading slash")
    @Param(name = "handler", value = "callback receiving StableCommandContext and returning the command result code")
    public void register(String name, ToIntFunction<StableCommandContext> handler) {
        register(name, 0, handler);
    }

    /// Registers a literal command gated by the given non-negative permission level.
    @Doc("Registers a literal command gated by a non-negative permission level.")
    @Param(name = "name", value = "non-blank literal command name without a leading slash")
    @Param(name = "permissionLevel", value = "minimum non-negative permission level (0-4)")
    @Param(name = "handler", value = "callback receiving StableCommandContext and returning the command result code")
    public void register(String name, int permissionLevel, ToIntFunction<StableCommandContext> handler) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Command name must not be blank");
        }
        if (permissionLevel < 0) {
            throw new IllegalArgumentException("Command permission level must be >= 0: " + permissionLevel);
        }
        if (handler == null) {
            throw new IllegalArgumentException("Command handler must not be null");
        }
        if (registrar == null) {
            throw new IllegalStateException("Command registration is unavailable on a detached command registration event");
        }
        registrar.register(name.trim(), permissionLevel, handler);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StableCommandRegistrationEvent that)) return false;
        return Objects.equals(this.environment, that.environment);
    }

    @Override
    public int hashCode() {
        return Objects.hash(environment);
    }

    @Override
    public String toString() {
        return "StableCommandRegistrationEvent{" + "environment='" + environment + "'" + "}";
    }
}
