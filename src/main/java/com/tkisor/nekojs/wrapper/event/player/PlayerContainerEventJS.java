package com.tkisor.nekojs.wrapper.event.player;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;

/// `PlayerEvents.containerOpened` and `containerClosed` report a player opening
/// or closing a menu. `event.menu` aliases `event.container`. The older event
/// names `inventoryOpened` and `inventoryClosed` are deprecated.
@Doc("Fired when a player opens or closes a container menu (PlayerEvents.containerOpened / containerClosed).")
@Doc("containerOpened also exists under the deprecated alias inventoryOpened; containerClosed under inventoryClosed.")
@Getter
public class PlayerContainerEventJS {

    @Doc("The player opening/closing the container.")
    private final ServerPlayer player;

    @Doc("The container menu being opened or closed (AbstractContainerMenu).")
    private final AbstractContainerMenu container;

    public PlayerContainerEventJS(ServerPlayer player, AbstractContainerMenu container) {
        this.player = player;
        this.container = container;
    }

    @Doc("Alias of container (the menu being opened/closed).")
    public AbstractContainerMenu getMenu() {
        return container;
    }
}
