package com.tkisor.nekojs.fabric.event;

import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.CommandEvents;
import com.tkisor.nekojs.bindings.event.StableCommandBridge;
import com.tkisor.nekojs.wrapper.event.server.CommandRegistryEventJS;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/// Tracks command trees built by Fabric until the server installs their dispatchers.
/// Keep the dispatcher out of the value so discarded trees can be collected.
final class FabricCommandRegistrations {
    private static final Map<CommandDispatcher<CommandSourceStack>, Registration> REGISTRATIONS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record Registration(CommandBuildContext registries, String environment, boolean beforeServer) {}

    private FabricCommandRegistrations() {}

    static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) ->
                onRegister(dispatcher, registries, environment == null ? "" : environment.name(),
                        FabricServerEventBindings.currentServer() == null));
    }

    static void onRegister(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext registries,
                           String environment, boolean beforeServer) {
        REGISTRATIONS.put(dispatcher, new Registration(registries, environment, beforeServer));
        if (!beforeServer && CommandEvents.REGISTER.hasListeners()) {
            CommandEvents.REGISTER.post(new CommandRegistryEventJS(dispatcher, registries, environment));
        }
    }

    static void postInstalled(CommandDispatcher<CommandSourceStack> dispatcher) {
        StableCommandBridge.deactivateDispatcher(dispatcher);
        Registration registration = REGISTRATIONS.get(dispatcher);
        if (registration == null || !CommandEvents.REGISTER.hasListeners()) return;

        if (registration.beforeServer()) {
            // Consume the deferred notification before invoking listeners, including reentrant ones.
            REGISTRATIONS.put(dispatcher, new Registration(registration.registries(), registration.environment(), false));
            CommandEvents.REGISTER.post(
                    new CommandRegistryEventJS(dispatcher, registration.registries(), registration.environment()));
        }
        if (CommandEvents.REGISTER.hasStableModuleListeners(ScriptType.SERVER)) {
            CommandEvents.REGISTER.postStableModuleNotification(
                    new InstalledRegistration(dispatcher, registration), ScriptType.SERVER);
        }
    }

    static boolean isInstalledRegistration(CommandRegistryEventJS event) {
        return event instanceof InstalledRegistration;
    }

    private static final class InstalledRegistration extends CommandRegistryEventJS {
        private InstalledRegistration(CommandDispatcher<CommandSourceStack> dispatcher, Registration registration) {
            super(dispatcher, registration.registries(), registration.environment());
        }
    }
}
