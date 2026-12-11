package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.stage.StageDefinition;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/// Throttles action-bar stage lock feedback per `(UUID, actionKey)` pair with bounded pruning of
/// expired cooldown entries.
final class StageFeedbackThrottler {

    private static final long FEEDBACK_COOLDOWN_TICKS = 20L;
    private static final int PRUNE_THRESHOLD = 256;
    private static final Map<CooldownKey, Long> FEEDBACK_COOLDOWNS = new ConcurrentHashMap<>();
    private static volatile long lastPruneTick;

    private record CooldownKey(UUID playerUuid, String actionKey) {
    }

    private StageFeedbackThrottler() {
    }

    static void notifyLockedRule(
            @Nullable Player player,
            @Nullable StageGateDeclaration rule,
            String cooldownKey
    ) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        String message;
        if (rule != null && !rule.lockedMessage().isBlank()) {
            message = rule.lockedMessage();
        } else if (rule != null) {
            message = "Requires stage: " + formatStageLabel(rule.stage());
        } else {
            message = "Action locked by progression stage";
        }
        notifyLockedMessage(serverPlayer, message, cooldownKey);
    }

    static void notifyLockedMessage(
            @Nullable Player player,
            String rawMessage,
            String cooldownKey
    ) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        long nowTick = serverPlayer.level().getGameTime();
        if (FEEDBACK_COOLDOWNS.size() >= PRUNE_THRESHOLD
                && Math.abs(nowTick - lastPruneTick) >= FEEDBACK_COOLDOWN_TICKS) {
            lastPruneTick = nowTick;
            FEEDBACK_COOLDOWNS.entrySet().removeIf(
                    entry -> Math.abs(nowTick - entry.getValue()) >= FEEDBACK_COOLDOWN_TICKS);
        }
        CooldownKey key = new CooldownKey(serverPlayer.getUUID(), cooldownKey);
        Long previousTick = FEEDBACK_COOLDOWNS.get(key);
        if (previousTick != null && Math.abs(nowTick - previousTick) < FEEDBACK_COOLDOWN_TICKS) {
            return;
        }
        FEEDBACK_COOLDOWNS.put(key, nowTick);
        String formatted = rawMessage.replace("{player}", serverPlayer.getScoreboardName());
        StageNotificationSender.sendActionBar(
                serverPlayer,
                Component.literal(formatted).withStyle(ChatFormatting.RED)
        );
    }

    static String formatStageLabel(String stage) {
        StageDefinition def = StageDomainOwner.activeStore().definition(stage);
        return def != null && !def.displayName().isBlank() ? def.displayName() : stage;
    }

    static void clearCooldowns() {
        FEEDBACK_COOLDOWNS.clear();
        lastPruneTick = 0L;
    }

    static void clearCooldownsFor(UUID playerUuid) {
        FEEDBACK_COOLDOWNS.keySet().removeIf(entry -> playerUuid.equals(entry.playerUuid()));
    }
}
