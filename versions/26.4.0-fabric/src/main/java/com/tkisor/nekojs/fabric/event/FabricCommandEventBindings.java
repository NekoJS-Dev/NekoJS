package com.tkisor.nekojs.fabric.event;

import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.api.event.StableCommandExecuteEvent;
import com.tkisor.nekojs.bindings.event.CommandEvents;
import com.tkisor.nekojs.wrapper.entity.StableEntities;
import com.tkisor.nekojs.wrapper.event.server.CommandRegistryEventJS;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseBox;
import net.minecraft.server.MinecraftServer;

/// Fabric 26.4 bridge for command events. Uses the installed `Commands` instance's own dispatcher
/// via [CommandBoxHandle] and rebuilds `ParseBox` / `SuggestionBox` after script commands register.
public final class FabricCommandEventBindings {

    /// Duck interface implemented by `MixinCommandsPerform` on 26.4 `Commands` instances.
    public interface CommandBoxHandle {
        CommandDispatcher<CommandSourceStack> nekojs$dispatcher();

        void nekojs$rebuildCommandBoxes();
    }

    private FabricCommandEventBindings() {}

    /// Registers Fabric event callbacks onto the corresponding NekoJS script event buses.
    public static void register() {
        FabricCommandRegistrations.register();
    }

    static void postInitialRegistration(MinecraftServer server) {
        postInstalledRegistration(server);
    }

    public static void postInstalledRegistration(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return;
        var commands = server.getCommands();
        if (!(commands instanceof CommandBoxHandle handle)) return;
        var dispatcher = handle.nekojs$dispatcher();
        if (dispatcher == null) return;
        FabricCommandRegistrations.postInstalled(dispatcher);
        handle.nekojs$rebuildCommandBoxes();
        var playerList = server.getPlayerList();
        if (playerList != null) {
            playerList.getPlayers().forEach(commands::sendCommands);
        }
    }

    public static boolean isInstalledRegistration(CommandRegistryEventJS event) {
        return FabricCommandRegistrations.isInstalledRegistration(event);
    }

    /// Dispatches `CommandEvents.command` before Brigadier executes a parsed command on the server.
    public static boolean postCommand(CommandSourceStack source, ParseBox.Result parseResults, String command) {
        if (!CommandEvents.COMMAND.hasListeners() || source == null) {
            return false;
        }
        var server = source.getServer();
        if (server == null || !server.isSameThread()) {
            return false;
        }
        String input = parseResults != null && parseResults.commandString() != null
                ? parseResults.commandString()
                : (command == null ? "" : command);
        return CommandEvents.COMMAND.post(new StableCommandExecuteEvent(
                input,
                source.getTextName(),
                StableEntities.wrap(source.getEntity())));
    }
}
