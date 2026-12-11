package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.inject.PlayerExtension;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EffectGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.ItemGate;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
//? if >=26.3 {
/*import net.minecraft.util.Prediction;
*///?}
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/// Performs periodic server-side enforcement of inventory, equipment, active mob effect, and
/// spatial region gates for survival and adventure players.
final class PeriodicStageEnforcer {

    private static final EquipmentSlot[] GATED_EQUIPMENT_SLOTS = {
            EquipmentSlot.HEAD,
            EquipmentSlot.CHEST,
            EquipmentSlot.LEGS,
            EquipmentSlot.FEET,
            EquipmentSlot.OFFHAND
    };

    private record SnapshotFlags(CompiledStageGateSnapshot snapshot, boolean hasItemRules, boolean hasEffectRules) {
    }

    private static volatile SnapshotFlags cachedFlags;

    private PeriodicStageEnforcer() {
    }

    private static SnapshotFlags flagsFor(CompiledStageGateSnapshot snapshot) {
        SnapshotFlags cached = cachedFlags;
        if (cached != null && cached.snapshot == snapshot) {
            return cached;
        }
        boolean hasItems = false;
        boolean hasEffects = false;
        for (StageGateDeclaration decl : snapshot.allDeclarations()) {
            if (decl instanceof ItemGate) {
                hasItems = true;
            } else if (decl instanceof EffectGate) {
                hasEffects = true;
            }
            if (hasItems && hasEffects) {
                break;
            }
        }
        SnapshotFlags computed = new SnapshotFlags(snapshot, hasItems, hasEffects);
        cachedFlags = computed;
        return computed;
    }

    static boolean isGateEnforcedPlayer(ServerPlayer player) {
        if (!player.isAlive() || StageGateEnforcer.isFakePlayer(player)) {
            return false;
        }
        GameType mode = player.gameMode.getGameModeForPlayer();
        return mode == GameType.SURVIVAL || mode == GameType.ADVENTURE;
    }

    static void enforcePlayer(
            ServerPlayer player,
            CompiledStageGateSnapshot currentSnapshot,
            StageReadView serverView,
            StageRegionGuard regionGuard
    ) {
        SnapshotFlags flags = flagsFor(currentSnapshot);
        StageReadView playerView = ((PlayerExtension) player).neko$getStages();

        if (flags.hasItemRules()) {
            boolean inventoryChanged = false;
            Inventory inventory = player.getInventory();

            // 1a. Enforce equipped armor and offhand slots.
            for (EquipmentSlot slot : GATED_EQUIPMENT_SLOTS) {
                ItemStack equipped = player.getItemBySlot(slot);
                if (equipped.isEmpty()) {
                    continue;
                }
                NekoId itemId = MinecraftStageRegistryAccess.itemId(equipped);
                if (itemId == null) {
                    continue;
                }
                ItemGate deniedStore = currentSnapshot.deniedItemRule(
                        itemId, playerView, serverView, ItemGate::allowInventoryStorage);
                if (deniedStore != null) {
                    player.setItemSlot(slot, ItemStack.EMPTY);
                    dropAndNotifyLockedItem(player, equipped, itemId, deniedStore);
                    inventoryChanged = true;
                } else {
                    ItemGate deniedEquip = currentSnapshot.deniedItemRule(
                            itemId, playerView, serverView, ItemGate::allowEquip);
                    if (deniedEquip != null) {
                        player.setItemSlot(slot, ItemStack.EMPTY);
                        if (!inventory.add(equipped) || !equipped.isEmpty()) {
                            dropLockedItem(player, equipped);
                        }
                        StageFeedbackThrottler.notifyLockedRule(player, deniedEquip, "item_equip:" + itemId);
                        inventoryChanged = true;
                    }
                }
            }

            // 1b. Enforce main inventory slots (hotbar + main inventory).
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                ItemStack stack = inventory.getItem(i);
                if (stack.isEmpty()) {
                    continue;
                }
                NekoId itemId = MinecraftStageRegistryAccess.itemId(stack);
                if (itemId == null) {
                    continue;
                }
                ItemGate deniedStore = currentSnapshot.deniedItemRule(
                        itemId, playerView, serverView, ItemGate::allowInventoryStorage);
                if (deniedStore != null) {
                    inventory.setItem(i, ItemStack.EMPTY);
                    dropAndNotifyLockedItem(player, stack, itemId, deniedStore);
                    inventoryChanged = true;
                }
            }

            if (inventoryChanged) {
                player.inventoryMenu.broadcastChanges();
            }
        }

        // 2. Enforce active mob effects.
        if (flags.hasEffectRules()) {
            Collection<MobEffectInstance> activeEffects = player.getActiveEffects();
            if (!activeEffects.isEmpty()) {
                List<Holder<MobEffect>> disallowedEffects = null;
                for (MobEffectInstance effectInstance : activeEffects) {
                    Holder<MobEffect> holder = effectInstance.getEffect();
                    NekoId effectId = MinecraftStageRegistryAccess.resolveEffectId(holder);
                    if (effectId != null && !currentSnapshot.canApplyEffect(effectId, playerView, serverView)) {
                        if (disallowedEffects == null) {
                            disallowedEffects = new ArrayList<>();
                        }
                        disallowedEffects.add(holder);
                    }
                }
                if (disallowedEffects != null) {
                    for (Holder<MobEffect> holder : disallowedEffects) {
                        player.removeEffect(holder);
                    }
                }
            }
        }

        // 3. Enforce spatial region gates.
        NekoId dimension = MinecraftStageRegistryAccess.dimensionId(player.level());
        if (dimension != null && currentSnapshot.hasRegionRules(dimension)) {
            regionGuard.rejectRegionMovement(
                    player, player.getX(), player.getY(), player.getZ(),
                    dimension, currentSnapshot, playerView, serverView
            );
        }
    }

    private static void dropAndNotifyLockedItem(
            ServerPlayer player,
            ItemStack stack,
            NekoId itemId,
            ItemGate deniedRule
    ) {
        dropLockedItem(player, stack);
        StageFeedbackThrottler.notifyLockedRule(player, deniedRule, "item_inv:" + itemId);
    }

    private static void dropLockedItem(ServerPlayer player, ItemStack stack) {
//? if >=26.3 {
/*        player.drop(stack, false, Prediction.SERVER_ONLY);
*///?} else {
        player.drop(stack, false);
//?}
    }
}
