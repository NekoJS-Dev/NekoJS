//? if neoforge {
//? if >=26 {
package com.tkisor.nekojs.command;

import com.tkisor.nekojs.bindings.event.NeoForgeCommandRegistration;
import com.tkisor.nekojs.client.ClientReloadExecutor;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import net.minecraft.commands.Commands;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/// Registers the `/nekojs` command tree on NeoForge 26.x.
public final class NekoJSCommands {

    private NekoJSCommands() {}

    /// Registers all `/nekojs` commands onto the Brigadier dispatcher.
    public static void register(RegisterCommandsEvent event, NekoRuntimeRoot root) {
        NekoJSCommandSupport.register(
                event.getDispatcher(),
                source -> Commands.LEVEL_GAMEMASTERS.check(source.permissions()),
                () -> root,
                task -> ClientReloadExecutor.execute(task),
                NeoForgeInformationCommands::containedFluid,
                NeoForgeCommandRegistration::postInstalled
        );
    }
}
//?}
//?}
