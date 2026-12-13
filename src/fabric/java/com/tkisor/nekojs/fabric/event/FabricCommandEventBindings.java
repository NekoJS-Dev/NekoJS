package com.tkisor.nekojs.fabric.event;

import com.mojang.brigadier.ParseResults;
import com.tkisor.nekojs.bindings.event.CommandEventThread;
import com.tkisor.nekojs.bindings.event.CommandEvents;
import com.tkisor.nekojs.wrapper.event.server.CommandRegistryEventJS;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

/**
 * Fabric bridge for command events: {@code CommandRegistrationCallback} (fires while the server
 * command tree is built, matching NeoForge's {@code RegisterCommandsEvent}) ->
 * {@code CommandEvents.register}, and {@code MixinCommandsPerform} -> {@code CommandEvents.command}.
 */
public final class FabricCommandEventBindings {

    private FabricCommandEventBindings() {}

    /** Registers Fabric event callbacks onto the corresponding NekoJS script event buses. */
    public static void register() {
        FabricCommandRegistrations.register();
    }

    static void postInitialRegistration(MinecraftServer server) {
        postInstalledRegistration(server);
    }

    public static void postInstalledRegistration(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return;
        FabricCommandRegistrations.postInstalled(server.getCommands().getDispatcher());
    }

    public static boolean isInstalledRegistration(CommandRegistryEventJS event) {
        return FabricCommandRegistrations.isInstalledRegistration(event);
    }

    /**
     * Dispatches {@code CommandEvents.command} before Brigadier executes a parsed command on the server.
     *
     * @return {@code true} if a script listener cancelled execution
     */
    public static boolean postCommand(ParseResults<CommandSourceStack> parseResults, String command) {
        if (!CommandEvents.COMMAND.hasListeners() || !CommandEventThread.isCurrent(parseResults)) {
            return false;
        }
        return CommandEvents.COMMAND.post(FabricStableEventProjections.commandExecute(parseResults, command));
    }
}
