//? if neoforge && >=26 {
package com.tkisor.nekojs.platform.compat;

import com.tkisor.nekojs.network.NetworkMessageHandler;
import com.tkisor.nekojs.network.NekoScriptPayload;
//? if >=26.4 {
/*import net.minecraft.server.permissions.Permissions;
*///?} else {
import net.minecraft.commands.Commands;
//?}
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/// Shared 26.x NeoForge implementation of [McPlatformCompat.Impl].
/// Registered through `META-INF/services/com.tkisor.nekojs.platform.compat.McPlatformCompat$Impl`.
public final class NeoForge26PlatformCompat implements McPlatformCompat.Impl {

    @Override
    public boolean isClientDist() {
        return FMLEnvironment.getDist() == Dist.CLIENT;
    }

    @Override
    public boolean isGameMaster(Player player) {
//? if >=26.4 {
/*        return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
*///?} else {
        return Commands.LEVEL_GAMEMASTERS.check(player.permissions());
//?}
    }

    @Override
    public void registerScriptPayload(PayloadRegistrar registrar) {
        registrar.playBidirectional(
                NekoScriptPayload.TYPE,
                NekoScriptPayload.CODEC,
                NetworkMessageHandler::handleScriptPayloadOnServer,
                NetworkMessageHandler::handleScriptPayloadOnClient
        );
    }
}
//?}
