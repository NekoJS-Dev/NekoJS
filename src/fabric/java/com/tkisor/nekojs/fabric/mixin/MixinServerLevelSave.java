package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricLevelEventBindingsV2;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProgressListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/// Fabric lacks a level-save callback. Post `LevelEvents.saved` when a non-skipped
/// server save returns normally. The event carries only the saved level.
@Mixin(ServerLevel.class)
public abstract class MixinServerLevelSave {

    @Inject(method = "save(Lnet/minecraft/util/ProgressListener;ZZ)V", at = @At("TAIL"))
    private void nekojs$onSave(ProgressListener progressListener, boolean flush, boolean skipSave,
                               CallbackInfo ci) {
        if (!skipSave) {
            FabricLevelEventBindingsV2.postSaved((ServerLevel) (Object) this);
        }
    }
}
