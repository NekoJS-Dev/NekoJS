package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.command.AddressArgument;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/// Registers NekoJS custom brigadier argument types for Fabric 26.4 via vanilla registry registration.
final class FabricArgumentTypes {

    private FabricArgumentTypes() {}

    static void register() {
        Registry.register(
                BuiltInRegistries.COMMAND_ARGUMENT_TYPE,
                Identifier.fromNamespaceAndPath(NekoJS.MODID, "address"),
                AddressArgument.TYPE);
    }
}
