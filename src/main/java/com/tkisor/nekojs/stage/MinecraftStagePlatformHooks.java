package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageDefinition;
import com.tkisor.nekojs.api.stage.StageNotifyOptions;
import com.tkisor.nekojs.core.stage.StagePlatformHooks;
import com.tkisor.nekojs.core.stage.StageStore;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.network.ClientDataSyncPacket;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/// Loader-neutral [StagePlatformHooks] implementation bound to a running [MinecraftServer].
///
/// Delivers full and incremental stage sync payloads over [ClientDataSyncPacket] using
/// [StageWireProtocol#CHANNEL_KEY], delegates notification formatting to [StageNotificationSender],
/// and resolves live online player names from the server player list.
public final class MinecraftStagePlatformHooks implements StagePlatformHooks {

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private final MinecraftServer server;
    private final Supplier<CompiledStageGateSnapshot> snapshotSupplier;
    private final Supplier<StageStore> storeSupplier;

    /// Creates platform stage hooks bound to `server` and `snapshotSupplier`, resolving player
    /// snapshots from [StageDomainOwner#activeStore()].
    public MinecraftStagePlatformHooks(
            MinecraftServer server,
            Supplier<CompiledStageGateSnapshot> snapshotSupplier
    ) {
        this(server, snapshotSupplier, StageDomainOwner::activeStore);
    }

    /// Creates platform stage hooks bound to `server`, `snapshotSupplier`, and `storeSupplier`.
    public MinecraftStagePlatformHooks(
            MinecraftServer server,
            Supplier<CompiledStageGateSnapshot> snapshotSupplier,
            Supplier<StageStore> storeSupplier
    ) {
        this.server = Objects.requireNonNull(server, "server");
        this.snapshotSupplier = Objects.requireNonNull(snapshotSupplier, "snapshotSupplier");
        this.storeSupplier = Objects.requireNonNull(storeSupplier, "storeSupplier");
    }

    @Override
    public boolean hasSyncRecipient(@Nullable String playerUuid) {
        return playerUuid == null ? hasOnlinePlayers() : findOnlinePlayer(playerUuid) != null;
    }

    @Override
    public void syncFullToPlayer(
            String playerUuid,
            Set<String> playerPermanent,
            Map<String, Long> playerTemporary,
            Set<String> serverPermanent,
            Map<String, Long> serverTemporary
    ) {
        syncFullToPlayer(playerUuid, playerPermanent, playerTemporary, serverPermanent, serverTemporary, false);
    }

    @Override
    public void resyncFullToPlayer(
            String playerUuid,
            Set<String> playerPermanent,
            Map<String, Long> playerTemporary,
            Set<String> serverPermanent,
            Map<String, Long> serverTemporary
    ) {
        syncFullToPlayer(playerUuid, playerPermanent, playerTemporary, serverPermanent, serverTemporary, true);
    }

    private void syncFullToPlayer(
            String playerUuid,
            Set<String> playerPermanent,
            Map<String, Long> playerTemporary,
            Set<String> serverPermanent,
            Map<String, Long> serverTemporary,
            boolean stateOnly
    ) {
        ServerPlayer player = findOnlinePlayer(playerUuid);
        if (player == null) {
            return;
        }
        String json = StageWireProtocol.encodeFullSync(
                playerPermanent,
                playerTemporary,
                serverPermanent,
                serverTemporary,
                snapshotSupplier.get(),
                stateOnly
        );
        sendStagePacket(player, json);
    }

    @Override
    public void syncPlayerDelta(
            String playerUuid,
            String action,
            @Nullable String stage,
            long remainingTicks
    ) {
        Objects.requireNonNull(action, "action");
        ServerPlayer player = findOnlinePlayer(playerUuid);
        if (player == null) {
            return;
        }
        Set<String> fullPermanent = null;
        Map<String, Long> fullTemporary = null;
        if ("replace".equalsIgnoreCase(action.trim())) {
            StageStore store = storeSupplier.get();
            if (store == null) {
                throw new IllegalStateException("Cannot sync player stage replacement without an active StageStore");
            }
            StageStore.StageSnapshot snapshot = store.playerSnapshot(playerUuid);
            fullPermanent = snapshot.permanent();
            fullTemporary = snapshot.temporary();
        }
        String json = StageWireProtocol.encodeDelta(
                "player",
                action,
                stage,
                remainingTicks,
                fullPermanent,
                fullTemporary
        );
        sendStagePacket(player, json);
    }

    @Override
    public void syncServerDelta(
            String action,
            @Nullable String stage,
            long remainingTicks,
            Set<String> fullServerPermanent,
            Map<String, Long> fullServerTemporary
    ) {
        Objects.requireNonNull(action, "action");
        if (!hasOnlinePlayers()) {
            return;
        }
        String json = StageWireProtocol.encodeDelta(
                "server",
                action,
                stage,
                remainingTicks,
                fullServerPermanent,
                fullServerTemporary
        );
        broadcastStagePacket(json);
    }

    @Override
    public void syncReplacement(
            @Nullable String playerUuid,
            Set<String> permanent,
            Map<String, Long> temporary,
            List<ReplacementChange> changes
    ) {
        if (playerUuid == null) {
            if (!hasOnlinePlayers()) {
                return;
            }
            String json = StageWireProtocol.encodeReplacement("server", permanent, temporary, changes);
            broadcastStagePacket(json);
            return;
        }
        ServerPlayer player = findOnlinePlayer(playerUuid);
        if (player == null) {
            return;
        }
        String json = StageWireProtocol.encodeReplacement("player", permanent, temporary, changes);
        sendStagePacket(player, json);
    }

    @Override
    public void notifyStageChange(
            String scope,
            @Nullable String playerUuid,
            String stage,
            boolean granted,
            @Nullable StageDefinition definition,
            @Nullable StageNotifyOptions options
    ) {
        StageNotifyOptions effectiveOptions = options != null ? options : StageNotifyOptions.DEFAULT;
        if (Boolean.TRUE.equals(effectiveOptions.silent())) {
            return;
        }
        List<ServerPlayer> recipients = resolveRecipients(scope, playerUuid);
        if (recipients.isEmpty()) {
            return;
        }
        StageNotificationSender.notifyStageChange(recipients, stage, granted, definition, effectiveOptions);
    }

    @Override
    public @Nullable String resolveOnlinePlayerName(String playerUuid) {
        ServerPlayer player = findOnlinePlayer(playerUuid);
        return player != null ? player.getScoreboardName() : null;
    }

    /// Sends a vehicle position correction packet to `driver` across 1.21.1 and 26.x.
    public static void sendVehicleCorrection(ServerPlayer driver, Entity vehicle) {
//? if >=26 {
        driver.connection.send(ClientboundMoveVehiclePacket.fromEntity(vehicle));
//?} else {
        /*driver.connection.send(new ClientboundMoveVehiclePacket(vehicle));
*///?}
    }

    /// Sends an action-bar overlay message to `player` across 1.21.1 and 26.x.
    public static void sendActionBar(ServerPlayer player, Component message) {
        StageNotificationSender.sendActionBar(player, message);
    }

    /// Plays a notification sound directly to `player` if `soundId` exists in the sound registry.
    public static void playNotifySound(ServerPlayer player, @Nullable NekoId soundId) {
        StageNotificationSender.playNotifySound(player, soundId);
    }

    private boolean hasOnlinePlayers() {
        return server.getPlayerList() != null && !server.getPlayerList().getPlayers().isEmpty();
    }

    private static void sendStagePacket(ServerPlayer player, String json) {
        PlayPacketDispatchers.get().sendToPlayer(
                player, new ClientDataSyncPacket(StageWireProtocol.CHANNEL_KEY, json));
    }

    private static void broadcastStagePacket(String json) {
        PlayPacketDispatchers.get().sendToAllPlayers(
                new ClientDataSyncPacket(StageWireProtocol.CHANNEL_KEY, json));
    }

    private @Nullable ServerPlayer findOnlinePlayer(@Nullable String playerUuid) {
        if (playerUuid == null || server.getPlayerList() == null) {
            return null;
        }
        String trimmed = playerUuid.trim();
        if (!UUID_PATTERN.matcher(trimmed).matches()) {
            return null;
        }
        return server.getPlayerList().getPlayer(UUID.fromString(trimmed));
    }

    private List<ServerPlayer> resolveRecipients(@Nullable String scope, @Nullable String playerUuid) {
        if (scope == null || scope.isBlank()) {
            throw new IllegalArgumentException(
                    "[NEKO-4070] Stage scope must be 'player' or 'server', got: " + scope);
        }
        String trimmed = scope.trim();
        boolean isServer;
        if ("server".equalsIgnoreCase(trimmed)) {
            isServer = true;
        } else if ("player".equalsIgnoreCase(trimmed)) {
            isServer = false;
        } else {
            throw new IllegalArgumentException(
                    "[NEKO-4070] Stage scope must be 'player' or 'server', got: " + scope);
        }
        if (server.getPlayerList() == null) {
            return List.of();
        }
        if (isServer) {
            return List.copyOf(server.getPlayerList().getPlayers());
        }
        ServerPlayer single = findOnlinePlayer(playerUuid);
        return single != null ? List.of(single) : List.of();
    }
}
