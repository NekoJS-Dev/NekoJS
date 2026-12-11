package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.inject.PlayerExtension;
import com.tkisor.nekojs.api.stage.StageHandle;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.BlockGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EntityGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.ItemGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.RegionGate;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;

/// Shared loader-neutral stage gate enforcement helper with throttled player feedback.
///
/// Evaluates item, block, crop, recipe, crafter, container, dimension, region, entity, mob effect,
/// enchantment, anvil, loot drop, and client tooltip checks against [StageDomainOwner#activeSnapshot()]
/// and [ClientStageMirror#SHARED].
public final class StageGateEnforcer {

    private static final ClassValue<Boolean> FAKE_PLAYER_CLASS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> cls = type; cls != null && cls != Player.class && cls != Object.class; cls = cls.getSuperclass()) {
                if (cls.getName().contains("FakePlayer")) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        }
    };

    private StageGateEnforcer() {
    }

    private static boolean isEmpty(CompiledStageGateSnapshot snapshot) {
        return snapshot == CompiledStageGateSnapshot.EMPTY
                || (snapshot.allDeclarations().isEmpty() && snapshot.inlineRecipes().isEmpty());
    }

    /// Paired player and server stage views used when evaluating a gate query.
    public record StageViews(StageReadView player, StageReadView server) {
    }

    /// Resolves the [StageViews] for `player`.
    public static StageViews viewsFor(@Nullable Player player) {
        if (player == null) {
            return new StageViews(StageHandle.EMPTY, StageDomainOwner.activeStore().serverHandle());
        }
        if (player.level().isClientSide()) {
            return new StageViews(ClientStageMirror.SHARED.playerView(), ClientStageMirror.SHARED.serverView());
        }
        if (isFakePlayer(player)) {
            return new StageViews(StageHandle.EMPTY, StageDomainOwner.activeStore().serverHandle());
        }
        return new StageViews(
                ((PlayerExtension) player).neko$getStages(),
                StageDomainOwner.activeStore().serverHandle()
        );
    }

    /// Returns `true` when `player` is a loader or mod fake player instance.
    public static boolean isFakePlayer(@Nullable Player player) {
        if (player == null) {
            return false;
        }
//? if neoforge {
        if (player instanceof net.neoforged.neoforge.common.util.FakePlayer) {
            return true;
        }
//?}
        return FAKE_PLAYER_CLASS.get(player.getClass());
    }

    /// Checks whether right-click using `stack` is permitted for `player`.
    public static boolean allowUseItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_use:", ItemGate::allowUse);
    }

    private static boolean allowUseItem(
            @Nullable Player player,
            ItemStack stack,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowItemAction(player, stack, snapshot, views, "item_use:", ItemGate::allowUse);
    }

    /// Checks whether equipping `stack` is permitted for `player`.
    public static boolean allowEquipItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_equip:",
                rule -> rule.allowEquip() && rule.allowInventoryStorage());
    }

    /// Checks whether picking up `stack` from the world is permitted for `player`.
    public static boolean allowPickUpItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_pickup:", ItemGate::allowPickup);
    }

    /// Checks whether dropping `stack` is permitted for `player`.
    public static boolean allowDropItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_drop:", ItemGate::allowDrop);
    }

    /// Checks whether attacking with `stack` is permitted for `player`.
    public static boolean allowAttackWithItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_attack:", ItemGate::allowAttack);
    }

    private static boolean allowAttackWithItem(
            @Nullable Player player,
            ItemStack stack,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowItemAction(player, stack, snapshot, views, "item_attack:", ItemGate::allowAttack);
    }

    /// Checks whether left-clicking `state` at `pos` while holding `heldStack` is permitted for `player`.
    public static boolean allowLeftClickBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state,
            ItemStack heldStack
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        StageViews views = viewsFor(player);
        if (!allowAttackWithItem(player, heldStack, snapshot, views)) {
            return false;
        }
        return allowInteractBlock(player, level, pos, state, snapshot, views)
                && allowBreakBlock(player, level, pos, state, snapshot, views);
    }

    /// Checks whether breaking `state` at `pos` in `level` is permitted for `player`.
    public static boolean allowBreakBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowBreakBlock(player, level, pos, state, snapshot, viewsFor(player));
    }

    private static boolean allowBreakBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowBlockAction(
                player, level, pos, state, MinecraftStageRegistryAccess.extractCropAge(state), snapshot, views,
                "block_break:", BlockGate::allowBreak,
                "region_break:", RegionGate::allowBreak
        );
    }

    /// Checks whether placing `state` at `pos` in `level` is permitted for `player`.
    public static boolean allowPlaceBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowBlockAction(
                player, level, pos, state, 0, snapshot, viewsFor(player),
                "block_place:", BlockGate::allowPlace,
                "region_place:", RegionGate::allowPlace
        );
    }

    /// Checks whether right-click interacting with `state` at `pos` is permitted for `player`.
    public static boolean allowInteractBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowInteractBlock(player, level, pos, state, snapshot, viewsFor(player));
    }

    private static boolean allowInteractBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowBlockAction(
                player, level, pos, state, MinecraftStageRegistryAccess.extractCropAge(state), snapshot, views,
                "block_interact:", BlockGate::allowInteract,
                "region_interact:", RegionGate::allowInteract
        );
    }

    /// Checks whether tool block modification (stripping, tilling, flattening) is permitted for `player`.
    public static boolean allowToolModifyBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowBlockAction(
                player, level, pos, state, 0, snapshot, viewsFor(player),
                "block_tool:", BlockGate::allowToolModify,
                "region_tool:", RegionGate::allowInteract
        );
    }

    /// Checks whether crafting or assembling `recipeId` producing `output` is permitted for `player`.
    public static boolean allowAssembleRecipe(
            @Nullable Player player,
            @Nullable NekoId recipeId,
            @Nullable NekoId recipeTypeId,
            ItemStack output
    ) {
        if (recipeId == null) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        StageViews views = viewsFor(player);
        var locked = snapshot.lockedRecipeRule(
                recipeId, recipeTypeId, MinecraftStageRegistryAccess.itemId(output), views.player(), views.server());
        if (locked == null) {
            return true;
        }
        if (locked.declaration() != null) {
            StageFeedbackThrottler.notifyLockedRule(player, locked.declaration(), "recipe:" + recipeId);
        } else {
            StageFeedbackThrottler.notifyLockedMessage(
                    player,
                    "Requires stage: " + StageFeedbackThrottler.formatStageLabel(locked.stage()),
                    "recipe:" + recipeId
            );
        }
        return false;
    }

    /// Checks whether an automated Crafter block may assemble `recipeId` using server stage state only.
    public static boolean allowCrafterRecipe(
            @Nullable NekoId recipeId,
            @Nullable NekoId recipeTypeId,
            ItemStack output
    ) {
        if (recipeId == null) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        StageReadView serverView = StageDomainOwner.activeStore().serverHandle();
        return snapshot.canAssembleRecipe(
                recipeId, recipeTypeId, MinecraftStageRegistryAccess.itemId(output), serverView, serverView);
    }

    /// Checks whether opening `menu` is permitted for `player`.
    public static boolean allowOpenContainer(
            @Nullable Player player,
            @Nullable AbstractContainerMenu menu
    ) {
        if (menu == null || menu instanceof InventoryMenu) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        NekoId menuId = MinecraftStageRegistryAccess.resolveMenuId(menu);
        if (menuId == null) {
            return true;
        }
        StageViews views = viewsFor(player);
        return denyIfLocked(
                player,
                snapshot.lockedContainerRule(menuId, views.player(), views.server()),
                "container_open:" + menuId
        );
    }

    /// Checks whether storing or transferring `stack` in `menu` is permitted for `player`.
    public static boolean allowContainerSlotClick(
            @Nullable Player player,
            @Nullable AbstractContainerMenu menu,
            ItemStack stack
    ) {
        return allowContainerSlotClick(player, menu, -1, stack);
    }

    public static boolean allowContainerSlotClick(
            @Nullable Player player,
            @Nullable AbstractContainerMenu menu,
            int slot,
            ItemStack stack
    ) {
        if (menu == null || menu instanceof InventoryMenu) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        NekoId id = MinecraftStageRegistryAccess.itemId(stack);
        if (id == null) {
            return true;
        }
        NekoId menuId = MinecraftStageRegistryAccess.resolveMenuId(menu);
        if (menuId != null && ((slot >= 0 && snapshot.isContainerSlotWhitelisted(menuId, slot))
                || snapshot.whitelistedContainers().contains(menuId))) {
            return true;
        }
        return allowItemAction(player, id, snapshot, viewsFor(player), "container_store:", ItemGate::allowContainerStorage);
    }

    /// Checks whether `entity` may travel into `targetDimensionId`.
    public static boolean allowEnterDimension(@Nullable Entity entity, NekoId targetDimensionId) {
        if (!(entity instanceof Player player) || targetDimensionId == null) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        StageViews views = viewsFor(player);
        return denyIfLocked(
                player,
                snapshot.lockedDimensionRule(targetDimensionId, views.player(), views.server()),
                "dimension:" + targetDimensionId
        );
    }

    /// Checks whether `player` may attack `target` (including main-hand weapon gate checks).
    public static boolean allowAttackEntity(@Nullable Player player, @Nullable Entity target) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        StageViews views = viewsFor(player);
        if (player != null && !allowAttackWithItem(player, player.getMainHandItem(), snapshot, views)) {
            return false;
        }
        return allowDamageEntity(player, target, snapshot, views);
    }

    public static boolean allowDamageEntity(@Nullable Player player, @Nullable Entity target) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowDamageEntity(player, target, snapshot, viewsFor(player));
    }

    private static boolean allowDamageEntity(
            @Nullable Player player,
            @Nullable Entity target,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowEntityAction(player, target, snapshot, views, "entity_attack:", EntityGate::allowAttack);
    }

    /// Checks whether `player` may right-click interact with `target` while holding `heldStack`.
    public static boolean allowInteractEntity(
            @Nullable Player player,
            @Nullable Entity target,
            ItemStack heldStack
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        StageViews views = viewsFor(player);
        if (!allowUseItem(player, heldStack, snapshot, views)) {
            return false;
        }
        return allowEntityAction(player, target, snapshot, views, "entity_interact:", EntityGate::allowInteract);
    }

    /// Checks whether `rider` may mount `mount`.
    public static boolean allowMountEntity(@Nullable Entity rider, @Nullable Entity mount) {
        if (!(rider instanceof Player player)) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowEntityAction(
                player, mount, snapshot, viewsFor(player),
                "entity_mount:", EntityGate::allowMount);
    }

    /// Checks whether mob effect `effectHolder` may be applied to `entity`.
    public static boolean allowApplyEffect(
            @Nullable LivingEntity entity,
            @Nullable Holder<MobEffect> effectHolder
    ) {
        if (!(entity instanceof Player player)) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        NekoId effectId = MinecraftStageRegistryAccess.resolveEffectId(effectHolder);
        if (effectId == null) {
            return true;
        }
        StageViews views = viewsFor(player);
        return denyIfLocked(
                player,
                snapshot.lockedEffectRule(effectId, views.player(), views.server()),
                "effect:" + effectId
        );
    }

    /// Checks whether `player` may claim anvil `output`, verifying both item gates and
    /// direct/stored enchantment gates on the resulting stack.
    public static boolean allowAnvilResult(@Nullable Player player, ItemStack output) {
        if (output.isEmpty()) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        StageViews views = viewsFor(player);

        if (!allowItemAction(player, output, snapshot, views, "anvil_item:", ItemGate::allowUse)) {
            return false;
        }

        ItemEnchantments directEnchants = output.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (!checkEnchantmentComponent(player, directEnchants, snapshot, views)) {
            return false;
        }

        ItemEnchantments storedEnchants = output.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        return checkEnchantmentComponent(player, storedEnchants, snapshot, views);
    }

    /// Filters entity death `drops` in-place against active `LootGate` declarations,
    /// removing disallowed drops or replacing them with configured fallback items.
    public static void filterEntityDrops(
            @Nullable LivingEntity victim,
            @Nullable Entity attacker,
            Collection<ItemEntity> drops
    ) {
        filterEntityDrops(victim, attacker, null, drops);
    }

    public static void filterEntityDrops(
            @Nullable LivingEntity victim,
            @Nullable Entity attacker,
            @Nullable NekoId lootTableId,
            Collection<ItemEntity> drops
    ) {
        if (drops == null || drops.isEmpty()) {
            return;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return;
        }
        Player killer = StageDamageActors.fromEntity(attacker);
        StageViews views = viewsFor(killer);
        NekoId sourceEntityTypeId = victim == null ? null : MinecraftStageRegistryAccess.entityTypeId(victim);
        Iterator<ItemEntity> iterator = drops.iterator();
        while (iterator.hasNext()) {
            ItemEntity drop = iterator.next();
            if (drop == null || drop.getItem().isEmpty()) {
                continue;
            }
            ItemStack original = drop.getItem();
            NekoId sourceTable = drop instanceof StageLootDrop loot ? loot.nekojs$takeLootTableId() : null;
            ItemStack filtered = filterLootStack(
                    killer, sourceTable == null ? lootTableId : sourceTable, sourceEntityTypeId, original, snapshot, views);
            if (filtered.isEmpty()) {
                iterator.remove();
            } else if (filtered != original) {
                drop.setItem(filtered);
            }
        }
    }

    public static ItemStack filterLootStack(
            @Nullable Player actor,
            @Nullable NekoId lootTableId,
            @Nullable Entity sourceEntity,
            ItemStack stack
    ) {
        if (stack.isEmpty()) {
            return stack;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return stack;
        }
        return filterLootStack(
                actor,
                lootTableId,
                sourceEntity == null ? null : MinecraftStageRegistryAccess.entityTypeId(sourceEntity),
                stack,
                snapshot,
                viewsFor(actor)
        );
    }

    private static ItemStack filterLootStack(
            @Nullable Player actor,
            @Nullable NekoId lootTableId,
            @Nullable NekoId sourceEntityTypeId,
            ItemStack stack,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        NekoId id = MinecraftStageRegistryAccess.itemId(stack);
        if (id == null) {
            return stack;
        }
        var locked = snapshot.lockedLootRule(
                id, lootTableId, sourceEntityTypeId,
                views.player(), views.server());
        if (locked == null) {
            return stack;
        }
        StageFeedbackThrottler.notifyLockedRule(actor, locked, "loot:" + locked.id());
        Item replacement = resolveReplacementItem(locked.replacementItem());
        return replacement == null || replacement == Items.AIR
                ? ItemStack.EMPTY : new ItemStack(replacement, stack.getCount());
    }

    /// Appends stage requirement lines (and applies optional locked display name masking) to client
    /// item tooltips using [ClientStageMirror#SHARED].
    public static void appendClientItemStageTooltip(ItemStack stack, List<Component> tooltipLines) {
        NekoId id = MinecraftStageRegistryAccess.itemId(stack);
        if (id == null) {
            return;
        }

        ClientStageMirror mirror = ClientStageMirror.SHARED;
        boolean hidden = mirror.isItemHidden(id);
        String lockedName = mirror.lockedItemName(id);
        List<String> requiredStages = mirror.requiredStagesForItem(id);
        if (!hidden && (lockedName == null || lockedName.isBlank()) && requiredStages.isEmpty()) {
            return;
        }

        StageReadView playerView = mirror.playerView();
        StageReadView serverView = mirror.serverView();
        List<String> missingStages = new ArrayList<>();
        for (String stage : requiredStages) {
            if (!playerView.has(stage) && !serverView.has(stage)) {
                missingStages.add(stage);
            }
        }

        boolean isLocked = hidden || (lockedName != null && !lockedName.isBlank()) || !missingStages.isEmpty();
        if (!isLocked) {
            return;
        }

        if (lockedName != null && !lockedName.isBlank() && !tooltipLines.isEmpty()) {
            tooltipLines.set(0, Component.literal(lockedName).withStyle(ChatFormatting.RED));
        }

        if (!missingStages.isEmpty()) {
            tooltipLines.add(
                    Component.literal("Requires stage: ")
                            .withStyle(ChatFormatting.GOLD)
                            .append(Component.literal(String.join(", ", missingStages)).withStyle(ChatFormatting.RED))
            );
        } else {
            tooltipLines.add(Component.literal("Requires unlocked stage").withStyle(ChatFormatting.RED));
        }
    }

    public static boolean allowUseEnchantment(@Nullable Player actor, Holder<Enchantment> enchantment, int level) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        return allowUseEnchantment(actor, enchantment, level, snapshot, viewsFor(actor));
    }

    private static boolean allowUseEnchantment(
            @Nullable Player actor,
            Holder<Enchantment> enchantment,
            int level,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        if (isEmpty(snapshot)) {
            return true;
        }
        NekoId id = enchantment.unwrapKey().map(MinecraftStageRegistryAccess::fromResourceKey).orElse(null);
        if (id == null) {
            return true;
        }
        return denyIfLocked(
                actor,
                snapshot.lockedEnchantmentRule(id, level, views.player(), views.server()),
                "enchant:" + id
        );
    }

    // ---- Shared internal helpers ----

    private static boolean allowItemAction(
            @Nullable Player player,
            @Nullable ItemStack stack,
            String actionPrefix,
            Predicate<ItemGate> actionAllowed
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (isEmpty(snapshot)) {
            return true;
        }
        NekoId id = MinecraftStageRegistryAccess.itemId(stack);
        if (id == null) {
            return true;
        }
        return allowItemAction(player, id, snapshot, viewsFor(player), actionPrefix, actionAllowed);
    }

    private static boolean allowItemAction(
            @Nullable Player player,
            @Nullable ItemStack stack,
            CompiledStageGateSnapshot snapshot,
            StageViews views,
            String actionPrefix,
            Predicate<ItemGate> actionAllowed
    ) {
        if (isEmpty(snapshot)) {
            return true;
        }
        NekoId id = MinecraftStageRegistryAccess.itemId(stack);
        if (id == null) {
            return true;
        }
        return allowItemAction(player, id, snapshot, views, actionPrefix, actionAllowed);
    }

    private static boolean allowItemAction(
            @Nullable Player player,
            NekoId id,
            CompiledStageGateSnapshot snapshot,
            StageViews views,
            String actionPrefix,
            Predicate<ItemGate> actionAllowed
    ) {
        return denyIfLocked(
                player,
                snapshot.deniedItemRule(id, views.player(), views.server(), actionAllowed),
                actionPrefix + id
        );
    }

    private static boolean allowBlockAction(
            @Nullable Player player,
            @Nullable Level level,
            @Nullable BlockPos pos,
            @Nullable BlockState state,
            int cropAge,
            CompiledStageGateSnapshot snapshot,
            StageViews views,
            String blockActionPrefix,
            Predicate<BlockGate> blockAllowed,
            String regionActionPrefix,
            Predicate<RegionGate> regionPermission
    ) {
        NekoId blockId = MinecraftStageRegistryAccess.blockId(state);
        if (blockId != null) {
            var denied = snapshot.deniedBlockRule(blockId, cropAge, views.player(), views.server(), blockAllowed);
            if (denied != null) {
                return denyIfLocked(player, denied, blockActionPrefix + blockId);
            }
        }
        NekoId dimId = MinecraftStageRegistryAccess.dimensionId(level);
        if (dimId == null || pos == null) {
            return true;
        }
        var lockedRegion = snapshot.deniedRegionRule(
                dimId, pos.getX(), pos.getY(), pos.getZ(), views.player(), views.server(), regionPermission);
        return denyIfLocked(player, lockedRegion, regionActionPrefix + dimId);
    }

    private static boolean allowEntityAction(
            @Nullable Player player,
            @Nullable Entity target,
            CompiledStageGateSnapshot snapshot,
            StageViews views,
            String actionPrefix,
            Predicate<EntityGate> actionAllowed
    ) {
        NekoId typeId = MinecraftStageRegistryAccess.entityTypeId(target);
        if (typeId == null) {
            return true;
        }
        return denyIfLocked(
                player,
                snapshot.deniedEntityRule(typeId, views.player(), views.server(), actionAllowed),
                actionPrefix + typeId
        );
    }

    private static boolean denyIfLocked(
            @Nullable Player player,
            @Nullable StageGateDeclaration locked,
            String cooldownKey
    ) {
        if (locked == null) {
            return true;
        }
        StageFeedbackThrottler.notifyLockedRule(player, locked, cooldownKey);
        return false;
    }

    private static boolean checkEnchantmentComponent(
            @Nullable Player player,
            ItemEnchantments enchantments,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        if (enchantments.isEmpty()) {
            return true;
        }
        for (Holder<Enchantment> holder : enchantments.keySet()) {
            int level = enchantments.getLevel(holder);
            if (level <= 0) {
                continue;
            }
            if (!allowUseEnchantment(player, holder, level, snapshot, views)) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable Item resolveReplacementItem(@Nullable NekoId replacementId) {
        Identifier mcId = MinecraftStageRegistryAccess.toMcIdOrNull(replacementId);
        if (mcId == null) {
            return null;
        }
        return BuiltInRegistries.ITEM.getOptional(mcId).orElse(null);
    }
}
