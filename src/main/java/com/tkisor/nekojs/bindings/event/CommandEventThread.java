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
/*    private static final ThreadLocal<java.util.ArrayDeque<CommandSourceStack>> ACTIVE_SOURCES =
            ThreadLocal.withInitial(java.util.ArrayDeque::new);

    public static void runWithSource(CommandSourceStack source, Runnable action) {
        var stack = ACTIVE_SOURCES.get();
        if (source != null) {
            stack.push(source);
        }
        try {
            action.run();
        } finally {
            if (source != null && !stack.isEmpty()) {
                stack.pop();
            }
            if (stack.isEmpty()) {
                ACTIVE_SOURCES.remove();
            }
        }
    }

    public static CommandSourceStack currentSource() {
        var stack = ACTIVE_SOURCES.get();
        return stack.isEmpty() ? null : stack.peek();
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
