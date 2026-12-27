package com.tkisor.nekojs.fabric.mixin.client;

import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Publishes the local player's tick without also observing remote players.
@Mixin(LocalPlayer.class)
public abstract class MixinLocalPlayerTick {

    @Inject(method = "tick()V", at = @At("HEAD"))
    private void nekojs$onTickPre(CallbackInfo ci) {
        FabricClientEventBindings.postPlayerTickPre((LocalPlayer) (Object) this);
    }

    @Inject(method = "tick()V", at = @At("TAIL"))
    private void nekojs$onTickPost(CallbackInfo ci) {
        FabricClientEventBindings.postPlayerTickPost((LocalPlayer) (Object) this);
    }
}
