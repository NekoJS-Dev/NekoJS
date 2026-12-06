package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;

/// Portable execution context passed to commands registered through [StableCommandRegistrationEvent].
@Doc("Portable execution context passed to a stable script command handler.")
public interface StableCommandContext {
    /// Returns the plain name of the invoking command source (player name, console name, or empty string).
    @Doc("Returns the plain name of the invoking command source.")
    @Return("non-null command source name")
    String sourceName();

    /// Returns whether the command source is a player.
    @Doc("Returns whether the command source is a player.")
    @Return("true when invoked by a player")
    boolean isPlayer();

    /// Returns whether the command source satisfies the given Minecraft permission level.
    @Doc("Returns whether the command source has at least the given permission level.")
    @Param(name = "level", value = "non-negative Minecraft permission level (0-4)")
    @Return("true when the command source satisfies the permission level")
    boolean hasPermission(int level);

    /// Returns the trailing argument text, or an empty string when invoked without arguments.
    @Doc("Returns the trailing argument string, or an empty string when invoked with no arguments.")
    @Return("non-null raw trailing arguments")
    String args();

    /// Sends a normal feedback message to the command source.
    @Doc("Sends a success feedback message to the command source.")
    @Param(name = "message", value = "plain text feedback message")
    void reply(String message);

    /// Sends an error message to the command source.
    @Doc("Sends a failure message to the command source.")
    @Param(name = "message", value = "plain text error message")
    void fail(String message);
}
