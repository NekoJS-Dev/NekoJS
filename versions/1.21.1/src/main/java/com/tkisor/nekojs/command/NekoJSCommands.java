package com.tkisor.nekojs.command;

import com.tkisor.nekojs.bindings.event.NeoForgeCommandRegistration;
import com.tkisor.nekojs.client.ClientReloadExecutor;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/// Registers the `/nekojs` server command tree on NeoForge 1.21.1.
public final class NekoJSCommands {

    private NekoJSCommands() {}

    /// Registers `/nekojs` subcommands with the server command dispatcher.
    public static void register(RegisterCommandsEvent event, NekoRuntimeRoot root) {
        NekoJSCommandSupport.register(
                event.getDispatcher(),
                source -> source.hasPermission(2),
                () -> root,
                task -> ClientReloadExecutor.execute(task),
                NeoForgeInformationCommands::containedFluid,
                NeoForgeCommandRegistration::postInstalled
        );
    }
}
