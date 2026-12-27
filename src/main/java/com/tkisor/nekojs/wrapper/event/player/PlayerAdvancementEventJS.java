package com.tkisor.nekojs.wrapper.event.player;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/// `PlayerEvents.advancement` fires once when a player completes an advancement
/// with display information. `advancement` is the holder, `id` its registry ID and
/// `displayName` the title, or `null` if the holder has no display.
@Doc("Fired when a player completes an advancement with display information (PlayerEvents.advancement).")
@Doc("event.advancement is the AdvancementHolder; event.id its Identifier; event.displayName the title or null.")
@Getter
public class PlayerAdvancementEventJS {

    @Doc("The player who earned the advancement.")
    private final ServerPlayer player;

    @Doc("The earned advancement (AdvancementHolder).")
    private final AdvancementHolder advancement;

    @Doc("Registry identifier of the advancement (advancement.id()).")
    private final Identifier id;

    @Doc("Display title of the advancement (Component), or null when the advancement has no display.")
    private final Component displayName;

    public PlayerAdvancementEventJS(ServerPlayer player, AdvancementHolder advancement) {
        this.player = player;
        this.advancement = advancement;
        this.id = advancement.id();
//? if >=26.3 {
/*        this.displayName = advancement.value().display().map(DisplayInfo::title).orElse(null);
*///?} else {
        this.displayName = advancement.value().display().map(DisplayInfo::getTitle).orElse(null);
//?}
    }
}
