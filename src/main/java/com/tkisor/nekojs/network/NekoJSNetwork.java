//? if neoforge {
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.client.gui.ErrorDashboardScreens;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.platform.compat.McPlatformCompat;
import com.tkisor.nekojs.wrapper.pdata.PDataSyncService;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.List;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;

@EventBusSubscriber(modid = NekoJS.MODID
//? if <26 {
        /*, bus = EventBusSubscriber.Bus.MOD
*///?}
)
public class NekoJSNetwork {
    @SubscribeEvent
    public static void register(final RegisterPayloadHandlersEvent event) {
        final PayloadRegistrar registrar = event.registrar("1");

        PlayPacketDispatchers.install(new NeoForgePlayPacketDispatcher());

        registrar.playToClient(ShowErrorListPacket.TYPE, ShowErrorListPacket.STREAM_CODEC, NekoJSNetwork::handleShowErrorListOnClient);
        registrar.playToClient(PDataSyncPacket.TYPE, PDataSyncPacket.STREAM_CODEC, NekoJSNetwork::handlePDataSyncOnClient);
        registrar.playToClient(PDataDeltaPacket.TYPE, PDataDeltaPacket.STREAM_CODEC,
                (data, context) -> context.enqueueWork(() -> PDataSyncService.acceptClientDelta(data)));
        registrar.playToClient(ClientDataSyncPacket.TYPE, ClientDataSyncPacket.STREAM_CODEC, ClientDataMessageHandler::handleOnClient);

        // Register each play payload type only once, even when scripts send in both directions.
        McPlatformCompat.get().registerScriptPayload(registrar);

        // The server sends pack hashes and bundles during configuration, before play begins.
        registrar.configurationToClient(PackHashListPayload.TYPE, PackHashListPayload.STREAM_CODEC, PackSyncMessageHandler::handleHashListOnClient);
        registrar.configurationToClient(PackBundlePayload.TYPE, PackBundlePayload.STREAM_CODEC, PackSyncMessageHandler::handleBundleOnClient);
        registrar.optional().configurationToClient(PackCacheExchange.Query.TYPE, PackCacheExchange.Query.STREAM_CODEC,
                PackSyncMessageHandler::handleCacheQuery);
        registrar.optional().configurationToServer(PackCacheExchange.Reply.TYPE, PackCacheExchange.Reply.STREAM_CODEC,
                PackSyncMessageHandler::handleCacheReply);

        // Only clients install the pack reload and disconnect hooks.
        if (McPlatformCompat.get().isClientDist()) {
            PackSyncClientConnections.install();
        }
    }

    /** Registers the configuration-phase task, once per player connection. When packSync is off, no task is registered. */
    @SubscribeEvent
    public static void registerConfigurationTasks(final RegisterConfigurationTasksEvent event) {
        PackSyncConfigurationTask.register(event);
    }

    /* ================= Client Handlers ================= */
    private static void handleShowErrorListOnClient(ShowErrorListPacket data, IPayloadContext context) {
        context.enqueueWork(() -> ClientHandler.showOrUpdateDashboard(data.errors(), data.openIfMissing()));
    }

    private static void handlePDataSyncOnClient(PDataSyncPacket data, IPayloadContext context) {
        context.enqueueWork(() -> PDataSyncService.acceptClientSync(data));
    }

    private static class ClientHandler {
        private static void showOrUpdateDashboard(List<ErrorSummaryDTO> errors, boolean openIfMissing) {
            ErrorDashboardScreens.showOrUpdate(errors, openIfMissing);
        }
    }

}
//?}
