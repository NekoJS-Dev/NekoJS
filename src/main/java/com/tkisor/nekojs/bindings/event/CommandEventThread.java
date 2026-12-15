package com.tkisor.nekojs.bindings.event;

import com.mojang.brigadier.ParseResults;
import net.minecraft.commands.CommandSourceStack;

public final class CommandEventThread {
    private CommandEventThread() {}

    public static boolean isCurrent(ParseResults<CommandSourceStack> parseResults) {
        if (parseResults == null || parseResults.getContext() == null) return false;
        var source = parseResults.getContext().getSource();
        if (source == null) return false;
        var server = source.getServer();
        return server != null && server.isSameThread();
    }
//? if >=26.4 && neoforge {
/*    private static final ThreadLocal<CommandSourceStack> ACTIVE_SOURCE = new ThreadLocal<>();

    public static void runWithSource(CommandSourceStack source, Runnable action) {
        if (source == null) {
            action.run();
            return;
        }
        CommandSourceStack previous = ACTIVE_SOURCE.get();
        ACTIVE_SOURCE.set(source);
        try {
            action.run();
        } finally {
            if (previous == null) {
                ACTIVE_SOURCE.remove();
            } else {
                ACTIVE_SOURCE.set(previous);
            }
        }
    }

    public static CommandSourceStack currentSource() {
        return ACTIVE_SOURCE.get();
    }

    public static boolean isCurrent(net.minecraft.commands.ParseBox.Result parseResults) {
        if (parseResults == null) return false;
        CommandSourceStack source = currentSource();
        var server = source != null
                ? source.getServer()
                : net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        return server != null && server.isSameThread();
    }
*///?}
}
