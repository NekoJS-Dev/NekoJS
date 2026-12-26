package com.tkisor.nekojs.fabric.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.bindings.event.ServerLevelEventThread;
import com.tkisor.nekojs.wrapper.event.item.ItemDroppedEventJS;
import com.tkisor.nekojs.wrapper.event.item.ItemEntityPickupEventJS;
import com.tkisor.nekojs.wrapper.event.item.ItemUseFinishedEventJS;
import com.tkisor.nekojs.wrapper.event.item.PlayerEntityInteractEventJS;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/// Routes Fabric item hooks to the shared [ItemEvents] buses.
public final class FabricItemEventBindingsV2 {

    private static final ThreadLocal<PlayerToss> PLAYER_TOSS = new ThreadLocal<>();
    private static final ThreadLocal<TossInsertion> TOSS_INSERTION = new ThreadLocal<>();

    private FabricItemEventBindingsV2() {}

    /// Runs `canPickUp` before `pickedUpPre`, stopping at the first cancellation.
    ///
    /// @return `true` to skip the pickup
    public static boolean postCanPickUp(Player player, ItemEntity itemEntity) {
        boolean anyListeners = ItemEvents.CAN_PICK_UP.hasListeners()
                || ItemEvents.PICKED_UP_PRE.hasListeners();
        if (!anyListeners) {
            return false;
        }
        ItemEntityPickupEventJS payload = new ItemEntityPickupEventJS(player, itemEntity);
        Item item = payload.getItem().getItem();
        boolean cancelled = ItemEvents.CAN_PICK_UP.post(payload, item);
        if (!cancelled) {
            cancelled = ItemEvents.PICKED_UP_PRE.post(payload, item);
        }
        return cancelled;
    }

    /// Posts the versioned pickup event when the item entity has been removed on the server.
    public static void postPickedUp(Player player, ItemEntity itemEntity) {
        if (!ItemEvents.PICKED_UP.hasListeners()) {
            return;
        }
        ItemEntityPickupEventJS payload = new ItemEntityPickupEventJS(player, itemEntity);
        ItemEvents.PICKED_UP.post(payload, payload.getItem().getItem());
    }

    public static boolean isStablePickupPost(ItemEntityPickupEventJS event) {
        return event instanceof StablePickupPost;
    }

    public static void postStablePickedUp(Player player, ItemEntity itemEntity, ItemStack pickedUp) {
        ItemEvents.PICKED_UP.postStableModuleNotification(
                new StablePickupPost(player, itemEntity, pickedUp), pickedUp.getItem(), ScriptType.SERVER);
    }

    private static final class StablePickupPost extends ItemEntityPickupEventJS {
        private StablePickupPost(Player player, ItemEntity itemEntity, ItemStack pickedUp) {
            super(player, itemEntity, pickedUp);
        }
    }

    /// Posts `dropped` before the server spawns the item entity.
    ///
    /// @return `true` to cancel the drop and suppress the spawn
    public static boolean postDropped(Player player, ItemStack stack) {
        return ItemEvents.DROPPED.hasListeners() && !stack.isEmpty()
                && ItemEvents.DROPPED.post(new ItemDroppedEventJS(player, stack), stack.getItem());
    }

    /// Finds the original stack before a menu click clears the cursor or removes items from a slot.
    public static ItemStack menuDropSource(int slotId, int button, ContainerInput action,
                                           ItemStack carried, List<Slot> slots) {
        if (slotId == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE && (button == 0 || button == 1)
                && (action == ContainerInput.PICKUP || action == ContainerInput.QUICK_MOVE)) {
            return carried;
        }
        if (action == ContainerInput.THROW && carried.isEmpty() && slotId >= 0 && slotId < slots.size()) {
            return slots.get(slotId).getItem();
        }
        return ItemStack.EMPTY;
    }

    /// Returns the overflow that still needs vanilla recovery after a denied drop.
    public static ItemStack restoreDeniedDrop(ServerPlayer player, ItemStack stack) {
        var menu = player.containerMenu != null ? player.containerMenu : player.inventoryMenu;
        return restoreDeniedDrop(stack, player.getInventory()::add, menu.getCarried(), menu::setCarried);
    }

    static ItemStack restoreDeniedDrop(ItemStack stack, Consumer<ItemStack> insert,
                                       ItemStack carried, Consumer<ItemStack> setCarried) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack remaining = stack.copy();
        insert.accept(remaining);
        if (remaining.isEmpty()) return ItemStack.EMPTY;
        if (carried.isEmpty()) {
            setCarried.accept(remaining);
            return ItemStack.EMPTY;
        }
        if (ItemStack.isSameItemSameComponents(carried, remaining)) {
            int moved = Math.min(carried.getMaxStackSize() - carried.getCount(), remaining.getCount());
            if (moved > 0) {
                carried.grow(moved);
                remaining.shrink(moved);
            }
        }
        return remaining;
    }

    private static boolean postPlayerToss(Player player, ItemEntity entity) {
        if (!ItemEvents.DROPPED.hasStableModuleListeners(ScriptType.SERVER)) return false;
        ItemStack stack = entity.getItem();
        return ItemEvents.DROPPED.postStableModuleCancellable(
                new PlayerTossEvent(player, stack), stack.getItem(), ScriptType.SERVER);
    }

    public static boolean isPlayerToss(ItemDroppedEventJS event) {
        return event instanceof PlayerTossEvent;
    }

    public static ItemEntity withPlayerToss(Player player, ItemStack stack, Supplier<ItemEntity> drop) {
        PlayerToss previous = PLAYER_TOSS.get();
        PLAYER_TOSS.set(new PlayerToss(player, stack));
        try {
            return drop.get();
        } finally {
            if (previous == null) {
                PLAYER_TOSS.remove();
            } else {
                PLAYER_TOSS.set(previous);
            }
        }
    }

    public static boolean takePlayerToss(Player player, ItemStack stack) {
        PlayerToss toss = PLAYER_TOSS.get();
        if (toss == null || toss.player() != player || toss.stack() != stack) {
            return false;
        }
        PLAYER_TOSS.remove();
        return true;
    }

    public static ItemEntity finishPlayerToss(ServerPlayer player, ItemStack stack, Supplier<ItemEntity> drop) {
        if (!ItemEvents.DROPPED.hasStableModuleListeners(ScriptType.SERVER)
                || !ServerLevelEventThread.isCurrent(player.level())) return drop.get();
        var previous = TOSS_INSERTION.get();
        var current = new TossInsertion(player, stack);
        TOSS_INSERTION.set(current);
        try {
            ItemEntity result;
            try {
                result = drop.get();
            } catch (RuntimeException | Error failure) {
                TOSS_INSERTION.remove();
                if (current.insertion != null) {
                    try {
                        current.insertion.run();
                    } catch (RuntimeException | Error insertionFailure) {
                        if (insertionFailure != failure) failure.addSuppressed(insertionFailure);
                    }
                }
                throw failure;
            }
            TOSS_INSERTION.remove();
            if (current.insertion == null) return result;
            if (result == current.entity && postPlayerToss(player, result)) return null;
            current.insertion.run();
            return result;
        } finally {
            if (previous == null) TOSS_INSERTION.remove();
            else TOSS_INSERTION.set(previous);
        }
    }

    public static boolean deferPlayerTossInsertion(LivingEntity player, ItemStack stack, Entity entity, Runnable insertion) {
        var current = TOSS_INSERTION.get();
        if (current == null || current.player != player || current.stack != stack || current.insertion != null
                || !(entity instanceof ItemEntity item)) return false;
        current.entity = item;
        current.insertion = insertion;
        return true;
    }

    private static final class TossInsertion {
        private final ServerPlayer player;
        private final ItemStack stack;
        private ItemEntity entity;
        private Runnable insertion;

        private TossInsertion(ServerPlayer player, ItemStack stack) {
            this.player = player;
            this.stack = stack;
        }
    }

    private record PlayerToss(Player player, ItemStack stack) {}

    private static final class PlayerTossEvent extends ItemDroppedEventJS {
        private PlayerTossEvent(Player player, ItemStack stack) {
            super(player, stack);
        }
    }

    /// Posts `foodEaten` when item use finishes.
    public static void postFoodEaten(LivingEntity entity, ItemStack stack, InteractionHand hand) {
        if (!ItemEvents.FOOD_EATEN.hasListeners() || stack.isEmpty()) {
            return;
        }
        ItemEvents.FOOD_EATEN.post(new ItemUseFinishedEventJS(entity, stack, hand), stack.getItem());
    }

    /// Posts `entityInteracted` before vanilla handles the interaction.
    ///
    /// @return `true` to skip the vanilla interaction
    public static boolean postEntityInteracted(ServerPlayer player, Entity target, ItemStack stack, InteractionHand hand) {
        if (!ItemEvents.ENTITY_INTERACTED.hasListeners()) {
            return false;
        }
        return ItemEvents.ENTITY_INTERACTED.post(
                new PlayerEntityInteractEventJS(player, target, stack, hand),
                stack.getItem());
    }

    public static boolean isStableInteraction(PlayerEntityInteractEventJS event) {
        return event instanceof StableEntityInteraction;
    }

    public static boolean postStableEntityInteracted(ServerPlayer player, Entity target, InteractionHand hand) {
        if (!ItemEvents.ENTITY_INTERACTED.hasStableModuleListeners(ScriptType.SERVER)) return false;
        ItemStack stack = player.getItemInHand(hand);
        return ItemEvents.ENTITY_INTERACTED.postStableModuleCancellable(
                new StableEntityInteraction(player, target, stack, hand), stack.getItem(), ScriptType.SERVER);
    }

    private static final class StableEntityInteraction extends PlayerEntityInteractEventJS {
        private StableEntityInteraction(ServerPlayer player, Entity target, ItemStack stack, InteractionHand hand) {
            super(player, target, stack, hand);
        }
    }
}
