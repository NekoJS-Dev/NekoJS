package com.tkisor.nekojs.wrapper.event.item;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/// Non-cancellable notification for completed item use. Despite the `ItemEvents.foodEaten`
/// name, the item need not be food. Use [#isFood()] to filter food items.
@Doc("Fired when a living entity finishes using an item (food eaten, potion drunk, bow shot, ...) — ItemEvents.foodEaten.")
@Doc("Fires for any item-use completion; use event.isFood() to filter to foods. Not cancellable.")
@Getter
public class ItemUseFinishedEventJS {

    @Doc("The living entity that used the item.")
    private final LivingEntity entity;

    @Doc("The item stack that was consumed / used.")
    private final ItemStack item;

    @Doc("The hand the item was used from (as returned by LivingEntity.getUsedItemHand()).")
    private final InteractionHand hand;

    public ItemUseFinishedEventJS(LivingEntity entity, ItemStack item, InteractionHand hand) {
        this.entity = entity;
        this.item = item;
        this.hand = hand;
    }

    @Doc("Whether the used item is food (has the FOOD data component, 26.x equivalent of isEdible()).")
    public boolean isFood() {
        return item.get(DataComponents.FOOD) != null;
    }
}
