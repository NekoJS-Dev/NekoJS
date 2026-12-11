package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.command.AddressArgument;
import net.fabricmc.fabric.api.command.v2.ArgumentTypeRegistry;
import net.minecraft.commands.synchronization.SingletonArgumentInfo;
import net.minecraft.resources.Identifier;

/// Registers NekoJS custom brigadier argument types for Fabric 26.1-26.3 via Fabric Command API.
final class FabricArgumentTypes {

    private FabricArgumentTypes() {}

    static void register() {
        ArgumentTypeRegistry.registerArgumentType(
                Identifier.fromNamespaceAndPath(NekoJS.MODID, "address"),
                AddressArgument.class,
                SingletonArgumentInfo.contextFree(AddressArgument::address));
    }
}
