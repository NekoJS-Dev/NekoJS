package com.tkisor.nekojs.fabric.event;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.tkisor.nekojs.api.event.StableClientEvent;
import com.tkisor.nekojs.api.event.StableClientInputEvent;
import com.tkisor.nekojs.api.event.StableCommandContext;
import com.tkisor.nekojs.api.event.StableCommandRegistrar;
import com.tkisor.nekojs.api.event.StableCommandRegistrationEvent;
import com.tkisor.nekojs.api.event.StablePlayerEvent;
import com.tkisor.nekojs.bindings.event.StableCommandBridge;
import com.tkisor.nekojs.wrapper.entity.StableEntities;
import com.tkisor.nekojs.wrapper.event.client.ClientCommandRegistryEventJS;
import com.tkisor.nekojs.wrapper.event.client.ClientPlayerNetworkEventJS;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;

import java.util.Objects;

/**
 * Client-side projections from Fabric client events and wrappers to portable stable event snapshots.
 */
public final class FabricClientStableEventProjections {
    private FabricClientStableEventProjections() {}

    /** Projects a named client lifecycle or tick stage into a {@link StableClientEvent}. */
    public static StableClientEvent stage(String stage) {
        return new StableClientEvent(stage);
    }

    /** Projects the local client {@link Player} into a {@link StablePlayerEvent} snapshot. */
    public static StablePlayerEvent clientPlayer(Player player) {
        return clientPlayer(player, null);
    }

    static StablePlayerEvent clientPlayer(Player player, Player originalPlayer) {
        var original = StableEntities.wrap(originalPlayer == player ? null : originalPlayer);
        if (player == null) {
            return StablePlayerEvent.forClient("", "", "", 0.0, 0.0, 0.0, null, original, null);
        }
        return StablePlayerEvent.forClient(
                player.getScoreboardName(),
                player.getStringUUID(),
                FabricStableEventProjections.dimensionOf(player.level()),
                player.getX(),
                player.getY(),
                player.getZ(),
                StableEntities.wrap(player),
                original,
                null);
    }

    /** Projects a {@link ClientPlayerNetworkEventJS} login/logout wrapper into a {@link StablePlayerEvent}. */
    public static StablePlayerEvent clientNetwork(ClientPlayerNetworkEventJS event) {
        return clientPlayer(event == null ? null : event.getPlayer());
    }

    /// Projects a [ClientCommandRegistryEventJS] wrapper into a [StableCommandRegistrationEvent].
    public static StableCommandRegistrationEvent clientCommandRegistry(ClientCommandRegistryEventJS event) {
        return new StableCommandRegistrationEvent(
                "CLIENT",
                event == null || event.getDispatcher() == null
                        ? null
                        : clientRegistrar(event.getDispatcher()));
    }

    private static StableCommandRegistrar clientRegistrar(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        return (name, permissionLevel, handler) -> {
            StableCommandBridge.Slot slot = StableCommandBridge.acquireClientSlot(dispatcher, name, permissionLevel, handler);
            if (slot == null) {
                return;
            }
            LiteralArgumentBuilder<FabricClientCommandSource> root = ClientCommands.literal(name)
                    .requires(source -> slot.isActive() && hasClientPermission(source, slot.permissionLevel()))
                    .executes(ctx -> slot.execute(new FabricClientCommandContext(ctx.getSource(), "")))
                    .then(ClientCommands.argument("args", StringArgumentType.greedyString())
                            .executes(ctx -> slot.execute(new FabricClientCommandContext(
                                    ctx.getSource(),
                                    StringArgumentType.getString(ctx, "args")))));
            dispatcher.register(root);
        };
    }

    private static boolean hasClientPermission(FabricClientCommandSource source, int level) {
        if (level <= 0) return true;
        if (source == null) return false;
        return StableCommandBridge.hasPermission(source.permissions(), level);
    }

    private record FabricClientCommandContext(FabricClientCommandSource source, String args)
            implements StableCommandContext {
        @Override
        public String sourceName() {
            var player = source == null ? null : source.getPlayer();
            return player == null ? "" : player.getScoreboardName();
        }

        @Override
        public boolean isPlayer() {
            return source != null && source.getPlayer() != null;
        }

        @Override
        public boolean hasPermission(int level) {
            return hasClientPermission(source, level);
        }

        @Override
        public void reply(String message) {
            if (source != null) {
                source.sendFeedback(Component.literal(Objects.requireNonNullElse(message, "")));
            }
        }

        @Override
        public void fail(String message) {
            if (source != null) {
                source.sendError(Component.literal(Objects.requireNonNullElse(message, "")));
            }
        }
    }

    /** Projects client interaction key input and the current local player. */
    public static StableClientInputEvent clientInteractionKey(
            boolean attack, boolean useItem, boolean pickBlock, InteractionHand hand, Player player) {
        return new StableClientInputEvent(
                attack, useItem, pickBlock, hand == null ? "" : hand.name(), StableEntities.wrap(player));
    }
}
