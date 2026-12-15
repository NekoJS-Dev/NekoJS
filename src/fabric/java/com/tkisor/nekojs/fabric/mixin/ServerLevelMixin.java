package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.fabric.event.FabricEntityEventBindings;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/// Lets stable listeners cancel player admission before `addPlayer`. Versioned listeners
/// receive a notification at the end of `addPlayer` or when `addEntity` returns `true`.
/// [MixinPersistentEntityJoin] handles non-player admission checks and post-join AI goals.
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {

    @Inject(method = "addPlayer", at = @At("HEAD"), cancellable = true)
    private void nekojs$onPlayerJoinLevel(ServerPlayer player, CallbackInfo ci) {
        if (FabricEntityEventBindings.postJoinLevelPre(player, (ServerLevel) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "addPlayer", at = @At("TAIL"), require = 1, allow = 1)
    private void nekojs$afterPlayerJoinLevel(ServerPlayer player, CallbackInfo ci) {
        FabricEntityEventBindings.postVersionedJoinLevel(player, (ServerLevel) (Object) this);
    }

    @Inject(method = "addEntity", at = @At("TAIL"), require = 1, allow = 1)
    private void nekojs$afterEntityJoin(Entity entity, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ()) {
            FabricEntityEventBindings.postVersionedJoinLevel(entity, (ServerLevel) (Object) this);
        }
    }
}
