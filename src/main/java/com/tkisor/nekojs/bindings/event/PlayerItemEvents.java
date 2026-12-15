package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventPublication;
import com.tkisor.nekojs.api.event.StablePlayerItemEvent;
import com.tkisor.nekojs.wrapper.event.player.InventoryChangedEventJS;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/// The loaders decide when to publish. Scripts select the same item ID on either loader.
final class PlayerItemEvents {
    private PlayerItemEvents() {}

    static <E> DispatchKey<E, Item> byItem(Function<E, ItemStack> stack) {
        return DispatchKey.of(Item.class, stack.andThen(ItemStack::getItem));
    }

    static <E> void stable(EventPublication<E> api, Predicate<E> when, Function<E, StablePlayerItemEvent> snapshot) {
        api.stable().when(when)
                .view(StablePlayerItemEvent.class, snapshot)
                .selector(String.class, MinecraftStableEventProjections::resolveItemSelector)
                .scriptTypes(ScriptType.SERVER);
    }

    static EventBusJS<InventoryChangedEventJS, Item> inventoryChanged(EventGroup group) {
        return group.server("inventoryChanged", InventoryChangedEventJS.class, byItem(InventoryChangedEventJS::getItem));
    }
}
