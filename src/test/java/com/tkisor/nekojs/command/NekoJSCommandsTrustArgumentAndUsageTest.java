package com.tkisor.nekojs.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Exercise the shared script commands on both loaders without initializing the game's permission registry.
class NekoJSCommandsTrustArgumentAndUsageTest {

    @Test
    void trustAddressArgumentAcceptsHostPortAndRootExecutesUsage() throws Exception {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(NekoJSCommandSupport.scriptCommands(dispatcher, () -> null, Runnable::run, server -> true));

        CommandNode<CommandSourceStack> root = dispatcher.getRoot().getChild("nekojs");
        assertNotNull(root, "/nekojs root must remain registered");
        assertNotNull(root.getCommand(), "bare /nekojs must execute the usage fallback (F3)");

        CommandNode<CommandSourceStack> trust = root.getChild("trust");
        assertNotNull(trust, "/nekojs trust must remain registered");
        assertTrue(root.getChild("untrust").getChild("address") instanceof ArgumentCommandNode<?, ?> revoke
                        && revoke.getType() instanceof AddressArgument,
                "resetting signing keys must use the same endpoint parser as trust");
        CommandNode<CommandSourceStack> address = trust.getChild("address");
        assertNotNull(address, "/nekojs trust must keep its address argument");
        assertTrue(address instanceof ArgumentCommandNode<?, ?> argumentNode
                        && argumentNode.getType() instanceof AddressArgument,
                "the trust address argument must use AddressArgument so unquoted host:port parses (F1), got: "
                        + address.getClass().getName());
        for (String command : new String[]{"trust", "untrust"}) {
            var parsed = dispatcher.parse("nekojs " + command + " [::1]:25566", (CommandSourceStack) null);
            assertFalse(parsed.getReader().canRead());
            assertNotNull(parsed.getContext().getCommand());
            assertEquals("[::1]:25566", parsed.getContext().getArguments().get("address").getResult());
        }
        assertEquals("address", address.getName(), "getAddress(context, \"address\") must keep resolving");

        // Usage is derived from the root's registered children.
        assertNotNull(root.getChild("reload"));
        assertNotNull(root.getChild("error"));
        assertNotNull(root.getChild("probe"));

        var selectorNode = root.getChild("packs").getChild("disable").getChild("id");
        assertTrue(selectorNode instanceof ArgumentCommandNode<?, ?>);
        var selectorArgument = ((ArgumentCommandNode<?, ?>) selectorNode).getType();
        StringReader selector = new StringReader("WORLD:demo");
        assertEquals("WORLD:demo", selectorArgument.parse(selector));
        assertEquals(0, selector.getRemainingLength(), "a qualified selector must be consumed without quotes");
    }
}
