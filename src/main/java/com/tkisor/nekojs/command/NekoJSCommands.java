//? if neoforge {
//? if >=26 {
package com.tkisor.nekojs.command;

import com.tkisor.nekojs.bindings.event.NeoForgeCommandRegistration;
import com.tkisor.nekojs.client.ClientReloadExecutor;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
//? if >=26.4 {
/*import net.minecraft.commands.Commands;
import net.minecraft.server.permissions.PermissionCheck;
*///?}
import net.minecraft.server.permissions.Permissions;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/// Registers the `/nekojs` command tree on NeoForge 26.x.
public final class NekoJSCommands {

    private NekoJSCommands() {}

    /// Registers all `/nekojs` commands onto the Brigadier dispatcher.
    public static void register(RegisterCommandsEvent event, NekoRuntimeRoot root) {
        NekoJSCommandSupport.register(
                event.getDispatcher(),
//? if >=26.4 {
/*                Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)),
*///?} else {
                source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER),
//?}
                () -> root,
                task -> ClientReloadExecutor.execute(task),
                NeoForgeInformationCommands::containedFluid,
                NeoForgeCommandRegistration::postInstalled
        );
    }
}
//?}
//?}
