//? if neoforge {
package com.tkisor.nekojs.command;

import com.tkisor.nekojs.NekoJS;
//? if >=26.4 {
/*import net.minecraft.commands.arguments.SerializableArgument;
*///?} else {
import net.minecraft.commands.synchronization.ArgumentTypeInfo;
import net.minecraft.commands.synchronization.ArgumentTypeInfos;
import net.minecraft.commands.synchronization.SingletonArgumentInfo;
//?}
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/// Registers custom Brigadier argument types for command tree synchronization.
/// Client and server must agree on each wire type. On versions with a class lookup,
/// the class map and the registry must share the same argument info instance.
public final class NekoJSArgumentTypes {

    private NekoJSArgumentTypes() {}

//? if >=26.4 {
/*    /// Returns the wire serialization type for [AddressArgument]. Package-visible for the JVM test.
    static SerializableArgument.Type<SerializableArgument.ContextFree<String>> addressArgumentType() {
        return AddressArgument.TYPE;
    }

    /// Mod-construction wiring: registers `nekojs:address` in `minecraft:command_argument_type`.
    public static void register(IEventBus modEventBus) {
        DeferredRegister<SerializableArgument.Type<?>> commandArgumentTypes =
                DeferredRegister.create(BuiltInRegistries.COMMAND_ARGUMENT_TYPE, NekoJS.MODID);
        commandArgumentTypes.register("address", NekoJSArgumentTypes::addressArgumentType);
        commandArgumentTypes.register(modEventBus);
    }
*///?} else {
    /// Registers [AddressArgument] with [ArgumentTypeInfos#registerByClass]
    /// and returns that same instance for the `nekojs:address` registry entry.
    static SingletonArgumentInfo<AddressArgument> addressArgumentInfo() {
        return ArgumentTypeInfos.registerByClass(AddressArgument.class,
                SingletonArgumentInfo.contextFree(AddressArgument::address));
    }

    /** Mod-construction wiring: registers {@code nekojs:address} in {@code minecraft:command_argument_type}. */
    public static void register(IEventBus modEventBus) {
        DeferredRegister<ArgumentTypeInfo<?, ?>> commandArgumentTypes =
                DeferredRegister.create(BuiltInRegistries.COMMAND_ARGUMENT_TYPE, NekoJS.MODID);
        commandArgumentTypes.register("address", NekoJSArgumentTypes::addressArgumentInfo);
        commandArgumentTypes.register(modEventBus);
    }
//?}
}
//?}
