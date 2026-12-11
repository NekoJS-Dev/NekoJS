package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageDefinition;
import com.tkisor.nekojs.api.stage.StageNotifyOptions;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
//? if >=26 {
import net.minecraft.data.AtlasIds;
import net.minecraft.network.chat.contents.objects.AtlasSprite;
import net.minecraft.world.item.BlockItem;
//?} else {
/*import com.tkisor.nekojs.api.inject.MutableComponentExtension;
import net.minecraft.world.item.ItemStack;
*///?}
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.UnaryOperator;

/// Formats and delivers title, subtitle, action-bar, chat, icon, and sound stage notifications
/// to online [ServerPlayer] recipients across supported Minecraft versions.
final class StageNotificationSender {

    private static final NekoId DEFAULT_GRANT_SOUND =
            NekoId.of("minecraft", "entity.player.levelup");

    private StageNotificationSender() {
    }

    static void notifyStageChange(
            List<ServerPlayer> recipients,
            String stage,
            boolean granted,
            @Nullable StageDefinition definition,
            StageNotifyOptions effectiveOptions
    ) {
        boolean showTitle = effectiveOptions.showTitle(definition);
        boolean showChat = effectiveOptions.showChat(definition);
        boolean showActionBar = effectiveOptions.showActionBar(definition);
        if (!showTitle && !showChat && !showActionBar) {
            return;
        }

        String stageLabel = definition != null && !definition.displayName().isBlank()
                ? definition.displayName()
                : stage;
        String baseTemplate = resolveBaseTemplate(granted, definition);
        String titleTemplate = definition != null && !granted
                ? resolveTemplate(definition.revokeTitle(), baseTemplate)
                : baseTemplate;
        String subtitleTemplate = definition == null ? "" : granted
                ? resolveTemplate(definition.grantSubtitle(), resolveTemplate(definition.description(), ""))
                : definition.revokeSubtitle();
        String chatTemplate = definition == null ? baseTemplate
                : resolveTemplate(granted ? definition.grantChat() : definition.revokeChat(), baseTemplate);
        String actionBarTemplate = definition == null ? baseTemplate
                : resolveTemplate(granted ? definition.grantActionBar() : definition.revokeActionBar(), baseTemplate);
        NekoId sound = definition == null ? null : definition.sound();
        if (sound == null && granted && showTitle) {
            sound = DEFAULT_GRANT_SOUND;
        }
        Identifier iconId = MinecraftStageRegistryAccess.toMcIdOrNull(definition == null ? null : definition.icon());
        UnaryOperator<Component> iconDecorator = resolveIconDecorator(iconId);
        ChatFormatting accent = granted ? ChatFormatting.GREEN : ChatFormatting.GOLD;

        for (ServerPlayer recipient : recipients) {
            if (recipient.connection == null) {
                continue;
            }
            String playerName = recipient.getScoreboardName();
            Component titleComponent = showTitle
                    ? buildComponent(titleTemplate, stageLabel, playerName, accent, iconDecorator) : null;
            Component subtitleComponent = titleComponent == null ? null
                    : subtitleTemplate.isBlank() ? Component.empty()
                    : buildComponent(subtitleTemplate, stageLabel, playerName, ChatFormatting.GRAY, UnaryOperator.identity());
            Component actionBarComponent = showActionBar
                    ? buildComponent(actionBarTemplate, stageLabel, playerName, accent, iconDecorator) : null;
            Component chatComponent = showChat
                    ? buildComponent(chatTemplate, stageLabel, playerName, accent, iconDecorator) : null;
//? if <26 {
            /*if (iconId != null && LegacyStageNotification.trySend(
                    recipient, iconId, titleComponent, subtitleComponent,
                    actionBarComponent, chatComponent)) {
                playNotifySound(recipient, sound);
                continue;
            }
*///?}
            if (titleComponent != null) {
                recipient.connection.send(new ClientboundSetTitlesAnimationPacket(10, 60, 10));
                recipient.connection.send(new ClientboundSetTitleTextPacket(titleComponent));
                recipient.connection.send(new ClientboundSetSubtitleTextPacket(subtitleComponent));
            }
            if (actionBarComponent != null) {
                sendActionBar(recipient, actionBarComponent);
            }
            if (chatComponent != null) {
                recipient.sendSystemMessage(chatComponent);
            }
            playNotifySound(recipient, sound);
        }
    }

    /// Sends an action-bar overlay message to `player` across 1.21.1 and 26.x.
    static void sendActionBar(ServerPlayer player, Component message) {
//? if >=26 {
        player.sendSystemMessage(message, true);
//?} else {
        /*player.displayClientMessage(message, true);
*///?}
    }

    /// Plays a notification sound directly to `player` if `soundId` exists in [BuiltInRegistries#SOUND_EVENT].
    static void playNotifySound(ServerPlayer player, @Nullable NekoId soundId) {
        if (player.connection == null || soundId == null) {
            return;
        }
        Identifier mcSoundId = MinecraftStageRegistryAccess.toMcIdOrNull(soundId);
        if (mcSoundId == null) {
            return;
        }
        SoundEvent sound = BuiltInRegistries.SOUND_EVENT.getOptional(mcSoundId).orElse(null);
        if (sound == null) {
            return;
        }
        player.connection.send(new ClientboundSoundPacket(
                BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                SoundSource.PLAYERS,
                player.getX(),
                player.getY(),
                player.getZ(),
                1.0F,
                1.0F,
                player.getRandom().nextLong()
        ));
    }

    private static String resolveBaseTemplate(boolean granted, @Nullable StageDefinition definition) {
        if (granted) {
            return definition != null
                    ? resolveTemplate(definition.grantTitle(), "Stage unlocked: {stage}")
                    : "Stage unlocked: {stage}";
        }
        return definition != null
                ? resolveTemplate(definition.revokeMessage(), "Stage removed: {stage}")
                : "Stage removed: {stage}";
    }

    private static String resolveTemplate(@Nullable String preferred, String fallback) {
        return preferred == null || preferred.isBlank() ? fallback : preferred;
    }

    private static Component buildComponent(
            String template,
            String stageLabel,
            String playerName,
            ChatFormatting color,
            UnaryOperator<Component> iconDecorator
    ) {
        Component formatted = Component.literal(
                template.replace("{stage}", stageLabel).replace("{player}", playerName)
        ).withStyle(color);
        return iconDecorator.apply(formatted);
    }

    private static UnaryOperator<Component> resolveIconDecorator(@Nullable Identifier iconId) {
        if (iconId == null) {
            return UnaryOperator.identity();
        }
        Item item = BuiltInRegistries.ITEM.getOptional(iconId).orElse(null);
//? if >=26 {
        String path = iconId.getPath();
        Identifier atlas;
        Identifier sprite;
        if (item != null) {
            boolean blockItem = item instanceof BlockItem;
            atlas = blockItem ? AtlasIds.BLOCKS : AtlasIds.ITEMS;
            sprite = iconId.withPrefix(blockItem ? "block/" : "item/");
        } else if (path.startsWith("item/") || path.startsWith("block/")) {
            atlas = path.startsWith("item/") ? AtlasIds.ITEMS : AtlasIds.BLOCKS;
            sprite = iconId;
        } else {
            atlas = AtlasIds.GUI;
            sprite = path.startsWith("textures/gui/sprites/") && path.endsWith(".png")
                    ? iconId.withPath(path.substring("textures/gui/sprites/".length(), path.length() - 4))
                    : iconId;
        }
        AtlasSprite atlasSprite = new AtlasSprite(atlas, sprite);
        return message -> Component.object(atlasSprite, Component.empty()).append(" ").append(message);
//?} else {
        /*ItemStack stack = item != null ? item.getDefaultInstance() : ItemStack.EMPTY;
        if (stack.isEmpty()) {
            return UnaryOperator.identity();
        }
        return message -> message instanceof MutableComponentExtension extension
                ? extension.neko$hoverItem(stack.copy())
                : message;
*///?}
    }
}
