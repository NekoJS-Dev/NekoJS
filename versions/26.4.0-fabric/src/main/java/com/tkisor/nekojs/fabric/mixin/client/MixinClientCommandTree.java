package com.tkisor.nekojs.fabric.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tkisor.nekojs.client.ClientEventThread;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import org.spongepowered.asm.mixin.Mixin;

/// Fabric 26.4 client command tree hooks: `handleCommands` moved to `ClientCommonPacketListenerImpl`,
/// while `handleLogin` remains on `ClientPacketListener`.
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class MixinClientCommandTree {

    @WrapMethod(method = "handleCommands(Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket;)V")
    private void nekojs$onCommandTree(ClientboundCommandsPacket packet, Operation<Void> original) {
        boolean onOwner = ClientEventThread.isCurrent();
        original.call(packet);
        if (onOwner && (Object) this instanceof ClientPacketListener listener) {
            FabricClientEventBindings.postClientCommandTree(listener);
        }
    }

    @Mixin(ClientPacketListener.class)
    public static abstract class Login {
        @WrapMethod(method = "handleLogin(Lnet/minecraft/network/protocol/game/ClientboundLoginPacket;)V")
        private void nekojs$onLoginCommands(ClientboundLoginPacket packet, Operation<Void> original) {
            if (!ClientEventThread.isCurrent()) {
                original.call(packet);
                return;
            }
            var previous = ClientCommands.getActiveDispatcher();
            original.call(packet);
            if (ClientCommands.getActiveDispatcher() != previous) {
                FabricClientEventBindings.postClientCommandTree((ClientPacketListener) (Object) this);
            }
        }
    }
}
