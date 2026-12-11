package com.tkisor.nekojs.fabric.event;

import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.StableCommandExecuteEvent;
import com.tkisor.nekojs.bindings.event.CommandEvents;
import com.tkisor.nekojs.bindings.event.StableCommandBridge;
import com.tkisor.nekojs.wrapper.entity.StableEntities;
import com.tkisor.nekojs.wrapper.event.server.CommandRegistryEventJS;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseBox;
import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.WeakHashMap;

/// Fabric 26.4 bridge for command events. Uses the installed `Commands` instance's own dispatcher
/// via [CommandBoxHandle] and rebuilds `ParseBox` / `SuggestionBox` after script commands register.
public final class FabricCommandEventBindings {

    /// Duck interface implemented by `MixinCommandsPerform` on 26.4 `Commands` instances.
    public interface CommandBoxHandle {
        CommandDispatcher<CommandSourceStack> nekojs$dispatcher();

        void nekojs$rebuildCommandBoxes();
    }

    private static final Map<CommandDispatcher<CommandSourceStack>, Registration> pendingRegistrations = new WeakHashMap<>();

    private record Registration(CommandBuildContext registries, String environment, boolean beforeServer) {}

    private FabricCommandEventBindings() {}

    /// Registers Fabric event callbacks onto the corresponding NekoJS script event buses.
    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            String name = environment == null ? "" : environment.name();
            boolean beforeServer = FabricServerEventBindings.currentServer() == null;
            synchronized (pendingRegistrations) {
                pendingRegistrations.put(dispatcher, new Registration(registryAccess, name, beforeServer));
            }
            if (!beforeServer && CommandEvents.REGISTER.hasListeners()) {
                CommandEvents.REGISTER.post(new CommandRegistryEventJS(dispatcher, registryAccess, name));
            }
        });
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
        StableCommandBridge.deactivateDispatcher(dispatcher);
        Registration registration;
        synchronized (pendingRegistrations) {
            registration = pendingRegistrations.get(dispatcher);
        }
        if (registration != null && CommandEvents.REGISTER.hasListeners()) {
            if (registration.beforeServer()) {
                synchronized (pendingRegistrations) {
                    pendingRegistrations.put(
                            dispatcher, new Registration(registration.registries(), registration.environment(), false));
                }
                CommandEvents.REGISTER.post(new CommandRegistryEventJS(dispatcher, registration.registries(), registration.environment()));
            }
            if (CommandEvents.REGISTER.hasStableModuleListeners(ScriptType.SERVER)) {
                CommandEvents.REGISTER.postStableModuleNotification(
                        new InstalledRegistration(dispatcher, registration.registries(), registration.environment()), ScriptType.SERVER);
            }
        }
        handle.nekojs$rebuildCommandBoxes();
        var playerList = server.getPlayerList();
        if (playerList != null) {
            playerList.getPlayers().forEach(commands::sendCommands);
        }
    }

    public static boolean isInstalledRegistration(CommandRegistryEventJS event) {
        return event instanceof InstalledRegistration;
    }

    private static final class InstalledRegistration extends CommandRegistryEventJS {
        private InstalledRegistration(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext registries, String environment) {
            super(dispatcher, registries, environment);
        }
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
