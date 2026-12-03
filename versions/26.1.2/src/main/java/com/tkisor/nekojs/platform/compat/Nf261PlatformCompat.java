package com.tkisor.nekojs.platform.compat;

import com.tkisor.nekojs.network.NetworkMessageHandler;
import com.tkisor.nekojs.network.NekoScriptPayload;
import net.minecraft.commands.Commands;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/// 26.1 implementation of [McPlatformCompat.Impl]: `FMLEnvironment.getDist()` gives the
/// dist, `Commands.LEVEL_GAMEMASTERS.check` gives the OP check, and the 4-argument
/// `playBidirectional` registers both directions with a separate handler for each side.
/// Registered through `META-INF/services/McPlatformCompat$Impl`.
public final class Nf261PlatformCompat implements McPlatformCompat.Impl {

    @Override
    public boolean isClientDist() {
        return FMLEnvironment.getDist() == Dist.CLIENT;
    }

    @Override
    public boolean isGameMaster(Player player) {
        return Commands.LEVEL_GAMEMASTERS.check(player.permissions());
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
