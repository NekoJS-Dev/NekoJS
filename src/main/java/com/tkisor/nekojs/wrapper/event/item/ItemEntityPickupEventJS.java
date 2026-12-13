package com.tkisor.nekojs.wrapper.event.item;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/// Pickup payload for `ItemEvents`. Returning `true` from `canPickUp` or its deprecated
/// alias `pickedUpPre` prevents pickup. `pickedUp` reports a successful pickup and
/// cannot be cancelled.
@Doc("Fired when a player is about to pick up / has picked up an item entity (ItemEvents.canPickUp / pickedUpPre / pickedUp).")
@Doc("canPickUp / pickedUpPre are cancellable: return true to prevent the pickup. pickedUp is not cancellable.")
@Getter
public class ItemEntityPickupEventJS {

    @Doc("The player touching the item.")
    private final Player player;

    @Doc("The item entity that is being / was picked up.")
    private final ItemEntity itemEntity;
    @Getter(lombok.AccessLevel.NONE)
    private final ItemStack pickedUpStack;

    public ItemEntityPickupEventJS(Player player, ItemEntity itemEntity) {
        this(player, itemEntity, null);
    }

    public ItemEntityPickupEventJS(Player player, ItemEntity itemEntity, ItemStack pickedUpStack) {
        this.player = player;
        this.itemEntity = itemEntity;
        this.pickedUpStack = pickedUpStack;
    }

    public ItemStack pickedUpStack() {
        return pickedUpStack == null ? getItem() : pickedUpStack;
    }

    @Doc("The item stack on the item entity.")
    public ItemStack getItem() {
        return itemEntity.getItem();
    }
}
