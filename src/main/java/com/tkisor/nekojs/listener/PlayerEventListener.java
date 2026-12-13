// Keep this 26.x listener in sync with its counterpart under versions/1.21.1/src.
//? if neoforge {
package com.tkisor.nekojs.listener;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.event.ScriptErrorReporter;
import com.tkisor.nekojs.core.error.NekoErrorUIHelper;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

@EventBusSubscriber(modid = NekoJS.MODID)
public class PlayerEventListener {

    // Client-side errors may not show up immediately.
    @SubscribeEvent
    public static void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            int errorCount = ScriptErrorReporter.errorCount();
            if (player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER) && errorCount > 0) {

                player.sendSystemMessage(NekoErrorUIHelper.getErrorComponent(errorCount), false);
            }
            InventoryChangeListener.getOrCreate(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerClone(PlayerEvent.Clone event) {
        // A cloned player has a new inventory menu and needs a new listener.
        InventoryChangeListener.getOrCreate(event.getEntity());
    }
}
//?}
