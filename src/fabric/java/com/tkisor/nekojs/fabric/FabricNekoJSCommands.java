package com.tkisor.nekojs.fabric;

import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.command.NekoJSCommandSupport;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.context.ContainerItemContext;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.minecraft.commands.CommandSourceStack;
//? if >=26.4 {
/*import net.minecraft.commands.Commands;
import net.minecraft.server.permissions.PermissionCheck;
*///?}
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

import java.util.function.Supplier;

/// Registers the `/nekojs` command tree on Fabric, delegating shared subcommands to `NekoJSCommandSupport`.
public final class FabricNekoJSCommands {

    private FabricNekoJSCommands() {}

    /// Registers the `/nekojs` command tree on Fabric command registration.
    public static void registerCallback(Supplier<NekoRuntimeRoot> rootProvider) {
        // Resolve the loader-owned root when a command executes, not during mod initialization.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                register(dispatcher, rootProvider));
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher, Supplier<NekoRuntimeRoot> rootProvider) {
        NekoJSCommandSupport.register(
                dispatcher,
//? if >=26.4 {
/*                Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)),
*///?} else {
                source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER),
//?}
                rootProvider,
                task -> FabricClientReloadExecutor.execute(task),
                FabricNekoJSCommands::containedFluid,
                FabricServerEventBindings::refreshGeneratedDataForReload
        );
    }

    private static Fluid containedFluid(ItemStack stack) {
        var storage = ContainerItemContext.withConstant(stack)
                .find(FluidStorage.ITEM);
        if (storage != null) {
            for (var view : storage) {
                if (!view.isResourceBlank() && view.getAmount() > 0) {
                    return view.getResource().getFluid();
                }
            }
        }
        return null;
    }
}
