package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricPlayerEventBindings;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Notifies scripts when an advancement with display information becomes complete,
/// regardless of whether it is announced. Recheck the synthetic callback on Minecraft upgrades.
@Mixin(PlayerAdvancements.class)
public abstract class PlayerAdvancementsMixin {

    @Shadow private ServerPlayer player;

    @Inject(method = "lambda$award$0", at = @At("HEAD"))
    private void nekojs$onAdvancementEarned(AdvancementHolder holder, DisplayInfo display, CallbackInfo ci) {
        FabricPlayerEventBindings.postAdvancement(player, holder);
    }

    @Inject(method = "lambda$award$0(Lnet/minecraft/advancements/AdvancementHolder;Lnet/minecraft/advancements/DisplayInfo;)V",
            at = @At("TAIL"), require = 1, allow = 1)
    private void nekojs$afterAdvancementAnnouncement(AdvancementHolder holder, DisplayInfo display, CallbackInfo ci) {
        FabricPlayerEventBindings.postStableAdvancement(player, holder);
    }
}
