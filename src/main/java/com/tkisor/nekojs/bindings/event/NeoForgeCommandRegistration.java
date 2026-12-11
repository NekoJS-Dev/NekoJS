package com.tkisor.nekojs.bindings.event;

import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.api.ScriptType;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Map;
import java.util.WeakHashMap;

public final class NeoForgeCommandRegistration {
    private static final Map<CommandDispatcher<CommandSourceStack>, Registration> PENDING = new WeakHashMap<>();

//? if >=26.4 {
/*    /// Duck interface implemented by `NeoForgeCommandsMixin` on 26.4 `Commands` instances.
    public interface CommandBoxHandle {
        CommandDispatcher<CommandSourceStack> nekojs$dispatcher();

        void nekojs$rebuildCommandBoxes();
    }
*///?}

    private NeoForgeCommandRegistration() {}

    private record Registration(Commands.CommandSelection environment, CommandBuildContext registries) {}

    static boolean capture(RegisterCommandsEvent event) {
        synchronized (PENDING) {
            PENDING.put(event.getDispatcher(), new Registration(event.getCommandSelection(), event.getBuildContext()));
        }
        return true;
    }

    static boolean isInstalled(RegisterCommandsEvent event) {
        return event instanceof InstalledRegistration;
    }

    public static void postInstalled(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return;
//? if >=26.4 {
/*        var commands = server.getCommands();
        if (!(commands instanceof CommandBoxHandle handle)) return;
        var dispatcher = handle.nekojs$dispatcher();
        if (dispatcher == null) return;
*///?} else {
        var dispatcher = server.getCommands().getDispatcher();
//?}
        StableCommandBridge.deactivateDispatcher(dispatcher);
        Registration registration;
        synchronized (PENDING) {
            registration = PENDING.get(dispatcher);
        }
        if (registration != null && CommandEvents.REGISTER.hasStableModuleListeners(ScriptType.SERVER)) {
            CommandEvents.REGISTER.postStableModuleNotification(
                    new InstalledRegistration(dispatcher, registration), ScriptType.SERVER);
        }
//? if >=26.4 {
/*        handle.nekojs$rebuildCommandBoxes();
        var playerList = server.getPlayerList();
        if (playerList != null) {
            playerList.getPlayers().forEach(commands::sendCommands);
        }
*///?}
    }

    private static final class InstalledRegistration extends RegisterCommandsEvent {
        private InstalledRegistration(CommandDispatcher<CommandSourceStack> dispatcher, Registration registration) {
            super(dispatcher, registration.environment(), registration.registries());
        }
    }
}
