package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.inject.PlayerExtension;
import com.tkisor.nekojs.api.stage.StageDefinition;
import com.tkisor.nekojs.api.stage.StageHandle;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration;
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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Shared loader-neutral stage gate enforcement helper with throttled player feedback.
 *
 * <p>Evaluates item, block, crop, recipe, crafter, container, dimension, region, entity, mob effect,
 * enchantment, anvil, loot drop, and client tooltip checks against {@link StageDomainOwner#activeSnapshot()}
 * and {@link ClientStageMirror#SHARED}. Locked actions send an action-bar message at most once per
 * {@code 20} game ticks per {@code (UUID, actionKey)} pair.
 */
public final class StageGateEnforcer {

    private static final long FEEDBACK_COOLDOWN_TICKS = 20L;
    private static final Map<CooldownKey, Long> FEEDBACK_COOLDOWNS = new ConcurrentHashMap<>();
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

    @FunctionalInterface
    private interface ItemActionCheck {
        boolean isAllowed(
                CompiledStageGateSnapshot snapshot,
                NekoId itemId,
                StageGateDeclaration.ItemGate locked,
                StageViews views
        );
    }

    @FunctionalInterface
    private interface BlockActionCheck {
        boolean isAllowed(
                CompiledStageGateSnapshot snapshot,
                NekoId blockId,
                @Nullable Integer cropAge,
                StageGateDeclaration.BlockGate locked,
                StageViews views
        );
    }

    @FunctionalInterface
    private interface EntityActionCheck {
        boolean isAllowed(
                CompiledStageGateSnapshot snapshot,
                NekoId entityTypeId,
                StageGateDeclaration.EntityGate locked,
                StageViews views
        );
    }

    /// Checks whether right-click using `stack` is permitted for `player`.
    public static boolean allowUseItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_use:",
                (snapshot, id, locked, views) -> locked.allowUse()
                        && snapshot.canUseItem(id, views.player(), views.server()));
    }

    private static boolean allowUseItem(
            @Nullable Player player,
            ItemStack stack,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowItemAction(player, stack, snapshot, views, "item_use:",
                (snap, id, locked, v) -> locked.allowUse() && snap.canUseItem(id, v.player(), v.server()));
    }

    public static boolean allowEquipItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_equip:",
                (snapshot, id, locked, views) -> locked.allowEquip()
                        && locked.allowInventoryStorage()
                        && snapshot.canEquipItem(id, views.player(), views.server())
                        && snapshot.canStoreInInventory(id, views.player(), views.server()));
    }

    /// Checks whether picking up `stack` from the world is permitted for `player`.
    public static boolean allowPickUpItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_pickup:",
                (snapshot, id, locked, views) -> locked.allowPickup()
                        && snapshot.canPickUpItem(id, views.player(), views.server()));
    }

    /// Checks whether dropping `stack` is permitted for `player`.
    public static boolean allowDropItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_drop:",
                (snapshot, id, locked, views) -> locked.allowDrop()
                        && snapshot.canDropItem(id, views.player(), views.server()));
    }

    /// Checks whether attacking with `stack` is permitted for `player`.
    public static boolean allowAttackWithItem(@Nullable Player player, ItemStack stack) {
        return allowItemAction(player, stack, "item_attack:",
                (snapshot, id, locked, views) -> locked.allowAttack()
                        && snapshot.canAttackWithItem(id, views.player(), views.server()));
    }

    private static boolean allowAttackWithItem(
            @Nullable Player player,
            ItemStack stack,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowItemAction(player, stack, snapshot, views, "item_attack:",
                (snap, id, locked, v) -> locked.allowAttack() && snap.canAttackWithItem(id, v.player(), v.server()));
    }

    static boolean allowLeftClickBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state,
            ItemStack heldStack
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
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
        return allowBreakBlock(player, level, pos, state, StageDomainOwner.activeSnapshot(), viewsFor(player));
    }

    private static boolean allowBreakBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowBlockAction(
                player, level, pos, state, extractCropAge(state), snapshot, views,
                "block_break:",
                (snap, blockId, cropAge, locked, v) -> locked.allowBreak()
                        && snap.canBreakBlock(blockId, cropAge, v.player(), v.server()),
                "region_break:",
                RegionGate::allowBreak
        );
    }

    /// Checks whether placing `state` at `pos` in `level` is permitted for `player`.
    public static boolean allowPlaceBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state
    ) {
        return allowBlockAction(
                player, level, pos, state, 0, StageDomainOwner.activeSnapshot(), viewsFor(player),
                "block_place:",
                (snap, blockId, cropAge, locked, v) -> locked.allowPlace()
                        && snap.canPlaceBlock(blockId, v.player(), v.server()),
                "region_place:",
                RegionGate::allowPlace
        );
    }

    /// Checks whether right-click interacting with `state` at `pos` is permitted for `player`.
    public static boolean allowInteractBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state
    ) {
        return allowInteractBlock(player, level, pos, state, StageDomainOwner.activeSnapshot(), viewsFor(player));
    }

    private static boolean allowInteractBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowBlockAction(
                player, level, pos, state, extractCropAge(state), snapshot, views,
                "block_interact:",
                (snap, blockId, cropAge, locked, v) -> locked.allowInteract()
                        && snap.canInteractBlock(blockId, cropAge, v.player(), v.server()),
                "region_interact:",
                RegionGate::allowInteract
        );
    }

    /// Checks whether tool block modification (stripping, tilling, flattening) is permitted for `player`.
    public static boolean allowToolModifyBlock(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            BlockState state
    ) {
        return allowBlockAction(
                player, level, pos, state, null, StageDomainOwner.activeSnapshot(), viewsFor(player),
                "block_tool:",
                (snap, blockId, cropAge, locked, v) -> locked.allowToolModify()
                        && snap.canToolModifyBlock(blockId, v.player(), v.server()),
                "region_tool:",
                RegionGate::allowInteract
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
        StageViews views = viewsFor(player);
        var locked = snapshot.lockedRecipeRule(recipeId, recipeTypeId, itemId(output), views.player(), views.server());
        if (locked == null) {
            return true;
        }
        if (locked.declaration() != null) {
            notifyLockedRule(player, locked.declaration(), "recipe:" + recipeId);
        } else {
            notifyLockedMessage(player, "Requires stage: " + formatStageLabel(locked.stage()), "recipe:" + recipeId);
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
        StageReadView serverView = StageDomainOwner.activeStore().serverHandle();
        return snapshot.canAssembleRecipe(recipeId, recipeTypeId, itemId(output), serverView, serverView);
    }

    /// Checks whether opening `menu` is permitted for `player`.
    public static boolean allowOpenContainer(
            @Nullable Player player,
            @Nullable AbstractContainerMenu menu
    ) {
        if (menu == null || menu instanceof InventoryMenu) {
            return true;
        }
        NekoId menuId = resolveMenuId(menu);
        if (menuId == null) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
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
            @Nullable Player player, @Nullable AbstractContainerMenu menu, int slot, ItemStack stack
    ) {
        if (menu == null || menu instanceof InventoryMenu) {
            return true;
        }
        NekoId id = itemId(stack);
        if (id == null) {
            return true;
        }
        NekoId menuId = resolveMenuId(menu);
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        if (menuId != null && ((slot >= 0 && snapshot.isContainerSlotWhitelisted(menuId, slot))
                || snapshot.whitelistedContainers().contains(menuId))) {
            return true;
        }
        return allowItemAction(player, id, snapshot, viewsFor(player), "container_store:",
                (snap, itemId, locked, views) -> locked.allowContainerStorage()
                        && snap.canStoreInContainer(itemId, menuId, views.player(), views.server()));
    }

    /// Checks whether `entity` may travel into `targetDimensionId`.
    public static boolean allowEnterDimension(@Nullable Entity entity, NekoId targetDimensionId) {
        if (!(entity instanceof Player player) || targetDimensionId == null) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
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
        StageViews views = viewsFor(player);
        if (player != null && !allowAttackWithItem(player, player.getMainHandItem(), snapshot, views)) {
            return false;
        }
        return allowDamageEntity(player, target, snapshot, views);
    }

    public static boolean allowDamageEntity(@Nullable Player player, @Nullable Entity target) {
        return allowDamageEntity(player, target, StageDomainOwner.activeSnapshot(), viewsFor(player));
    }

    private static boolean allowDamageEntity(
            @Nullable Player player,
            @Nullable Entity target,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        return allowEntityAction(player, target, snapshot, views, "entity_attack:",
                (snap, typeId, locked, v) -> locked.allowAttack()
                        && snap.canAttackEntity(typeId, v.player(), v.server()));
    }

    /// Checks whether `player` may right-click interact with `target` while holding `heldStack`.
    public static boolean allowInteractEntity(
            @Nullable Player player,
            @Nullable Entity target,
            ItemStack heldStack
    ) {
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        StageViews views = viewsFor(player);
        if (!allowUseItem(player, heldStack, snapshot, views)) {
            return false;
        }
        return allowEntityAction(player, target, snapshot, views, "entity_interact:",
                (snap, typeId, locked, v) -> locked.allowInteract()
                        && snap.canInteractEntity(typeId, v.player(), v.server()));
    }

    /// Checks whether `rider` may mount `mount`.
    public static boolean allowMountEntity(@Nullable Entity rider, @Nullable Entity mount) {
        if (!(rider instanceof Player player)) {
            return true;
        }
        return allowEntityAction(player, mount, StageDomainOwner.activeSnapshot(), viewsFor(player), "entity_mount:",
                (snap, typeId, locked, v) -> locked.allowMount()
                        && snap.canMountEntity(typeId, v.player(), v.server()));
    }

    /// Checks whether mob effect `effectHolder` may be applied to `entity`.
    public static boolean allowApplyEffect(
            @Nullable LivingEntity entity,
            @Nullable Holder<MobEffect> effectHolder
    ) {
        if (!(entity instanceof Player player)) {
            return true;
        }
        NekoId effectId = resolveEffectId(effectHolder);
        if (effectId == null) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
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
        if (output == null || output.isEmpty()) {
            return true;
        }
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        StageViews views = viewsFor(player);

        if (!allowItemAction(player, output, snapshot, views, "anvil_item:",
                (snap, id, locked, v) -> locked.allowUse() && snap.canUseItem(id, v.player(), v.server()))) {
            return false;
        }

        ItemEnchantments directEnchants = output.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (!checkEnchantmentComponent(player, directEnchants, snapshot, views)) {
            return false;
        }

        ItemEnchantments storedEnchants = output.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        return checkEnchantmentComponent(player, storedEnchants, snapshot, views);
    }

    /**
     * Filters entity death {@code drops} in-place against active {@code LootGate} declarations,
     * removing disallowed drops or replacing them with configured fallback items.
     */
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
        if (drops == null || drops.isEmpty()) return;
        Player killer = attacker instanceof Player player ? player : null;
        CompiledStageGateSnapshot snapshot = StageDomainOwner.activeSnapshot();
        StageViews views = viewsFor(killer);
        NekoId sourceEntityTypeId = victim == null ? null : entityTypeId(victim);
        Iterator<ItemEntity> iterator = drops.iterator();
        while (iterator.hasNext()) {
            ItemEntity drop = iterator.next();
            if (drop == null || drop.getItem().isEmpty()) continue;
            ItemStack original = drop.getItem();
            NekoId sourceTable = drop instanceof StageLootDrop loot ? loot.nekojs$takeLootTableId() : null;
            ItemStack filtered = filterLootStack(
                    killer, sourceTable == null ? lootTableId : sourceTable, sourceEntityTypeId, original, snapshot, views);
            if (filtered.isEmpty()) iterator.remove();
            else if (filtered != original) drop.setItem(filtered);
        }
    }

    public static ItemStack filterLootStack(
            @Nullable Player actor,
            @Nullable NekoId lootTableId,
            @Nullable Entity sourceEntity,
            ItemStack stack
    ) {
        if (stack.isEmpty()) return stack;
        return filterLootStack(
                actor,
                lootTableId,
                sourceEntity == null ? null : entityTypeId(sourceEntity),
                stack,
                StageDomainOwner.activeSnapshot(),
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
        NekoId id = itemId(stack);
        if (id == null) return stack;
        var locked = snapshot.lockedLootRule(
                id, lootTableId, sourceEntityTypeId,
                views.player(), views.server());
        if (locked == null) return stack;
        notifyLockedRule(actor, locked, "loot:" + locked.id());
        Item replacement = resolveReplacementItem(locked.replacementItem());
        return replacement == null || replacement == Items.AIR
                ? ItemStack.EMPTY : new ItemStack(replacement, stack.getCount());
    }

    /// Appends stage requirement lines (and applies optional locked display name masking) to client
    /// item tooltips using [ClientStageMirror#SHARED].
    public static void appendClientItemStageTooltip(ItemStack stack, List<Component> tooltipLines) {
        if (tooltipLines == null) {
            return;
        }
        NekoId id = itemId(stack);
        if (id == null) {
            return;
        }

        ClientStageMirror mirror = ClientStageMirror.SHARED;
        StageReadView playerView = mirror.playerView();
        StageReadView serverView = mirror.serverView();

        boolean hidden = mirror.isItemHidden(id);
        String lockedName = mirror.lockedItemName(id);
        List<String> requiredStages = mirror.requiredStagesForItem(id);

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

    // ---- Shared internal helpers ----

    /** Resolves the portable {@link NekoId} for a non-empty {@link ItemStack}'s item. */
    public static @Nullable NekoId itemId(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key != null ? MinecraftStageRegistryAccess.fromMcId(key) : null;
    }

    /** Resolves the portable dimension {@link NekoId} of {@code level}. */
    public static @Nullable NekoId dimensionId(@Nullable Level level) {
        if (level == null || level.dimension() == null) {
            return null;
        }
        return MinecraftStageRegistryAccess.fromResourceKey(level.dimension());
    }

    /** Resolves the portable {@link NekoId} of a {@link Holder} wrapping a {@link MobEffect}. */
    public static @Nullable NekoId resolveEffectId(@Nullable Holder<MobEffect> effectHolder) {
        if (effectHolder == null) {
            return null;
        }
        NekoId unwrapped = effectHolder.unwrapKey()
                .map(MinecraftStageRegistryAccess::fromResourceKey)
                .orElse(null);
        if (unwrapped != null) {
            return unwrapped;
        }
        if (effectHolder.isBound()) {
            Identifier key = BuiltInRegistries.MOB_EFFECT.getKey(effectHolder.value());
            if (key != null) {
                return MinecraftStageRegistryAccess.fromMcId(key);
            }
        }
        return null;
    }

    static void notifyLockedRule(
            @Nullable Player player,
            @Nullable StageGateDeclaration rule,
            String cooldownKey
    ) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        String message;
        if (rule != null && !rule.lockedMessage().isBlank()) {
            message = rule.lockedMessage();
        } else if (rule != null) {
            message = "Requires stage: " + formatStageLabel(rule.stage());
        } else {
            message = "Action locked by progression stage";
        }
        notifyLockedMessage(serverPlayer, message, cooldownKey);
    }

    static void notifyLockedMessage(
            @Nullable Player player,
            String rawMessage,
            String cooldownKey
    ) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        long nowTick = serverPlayer.level().getGameTime();
        CooldownKey key = new CooldownKey(serverPlayer.getUUID(), cooldownKey);
        Long previousTick = FEEDBACK_COOLDOWNS.get(key);
        if (previousTick != null && Math.abs(nowTick - previousTick) < FEEDBACK_COOLDOWN_TICKS) {
            return;
        }
        FEEDBACK_COOLDOWNS.put(key, nowTick);
        String formatted = rawMessage.replace("{player}", serverPlayer.getScoreboardName());
        MinecraftStagePlatformHooks.sendActionBar(
                serverPlayer,
                Component.literal(formatted).withStyle(ChatFormatting.RED)
        );
    }

    static void clearCooldowns() {
        FEEDBACK_COOLDOWNS.clear();
    }

    static void clearCooldownsFor(UUID playerUuid) {
        if (playerUuid == null) {
            return;
        }
        FEEDBACK_COOLDOWNS.keySet().removeIf(entry -> playerUuid.equals(entry.playerUuid()));
    }

    public static boolean allowUseEnchantment(@Nullable Player actor, Holder<Enchantment> enchantment, int level) {
        StageViews views = viewsFor(actor);
        return allowUseEnchantment(actor, enchantment, level, StageDomainOwner.activeSnapshot(), views);
    }

    private static boolean allowUseEnchantment(@Nullable Player actor, Holder<Enchantment> enchantment,
                                               int level, CompiledStageGateSnapshot snapshot, StageViews views) {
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

    private static boolean allowItemAction(
            @Nullable Player player,
            @Nullable ItemStack stack,
            String actionPrefix,
            ItemActionCheck check
    ) {
        NekoId id = itemId(stack);
        if (id == null) {
            return true;
        }
        return allowItemAction(player, id, StageDomainOwner.activeSnapshot(), viewsFor(player), actionPrefix, check);
    }

    private static boolean allowItemAction(
            @Nullable Player player,
            @Nullable ItemStack stack,
            CompiledStageGateSnapshot snapshot,
            StageViews views,
            String actionPrefix,
            ItemActionCheck check
    ) {
        NekoId id = itemId(stack);
        if (id == null) {
            return true;
        }
        return allowItemAction(player, id, snapshot, views, actionPrefix, check);
    }

    private static boolean allowItemAction(
            @Nullable Player player,
            NekoId id,
            CompiledStageGateSnapshot snapshot,
            StageViews views,
            String actionPrefix,
            ItemActionCheck check
    ) {
        var locked = snapshot.lockedItemRule(id, views.player(), views.server());
        if (locked == null || check.isAllowed(snapshot, id, locked, views)) {
            return true;
        }
        return denyIfLocked(player, locked, actionPrefix + id);
    }

    private static boolean allowBlockAction(
            @Nullable Player player,
            @Nullable Level level,
            @Nullable BlockPos pos,
            @Nullable BlockState state,
            @Nullable Integer cropAge,
            CompiledStageGateSnapshot snapshot,
            StageViews views,
            String blockActionPrefix,
            BlockActionCheck blockCheck,
            String regionActionPrefix,
            Predicate<RegionGate> regionPermission
    ) {
        NekoId blockId = blockId(state);
        if (blockId != null) {
            var locked = snapshot.lockedBlockRule(blockId, cropAge, views.player(), views.server());
            if (locked != null && !blockCheck.isAllowed(snapshot, blockId, cropAge, locked, views)) {
                return denyIfLocked(player, locked, blockActionPrefix + blockId);
            }
        }
        NekoId dimId = dimensionId(level);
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
            EntityActionCheck check
    ) {
        NekoId typeId = entityTypeId(target);
        if (typeId == null) {
            return true;
        }
        var locked = snapshot.lockedEntityRule(typeId, views.player(), views.server());
        if (locked == null || check.isAllowed(snapshot, typeId, locked, views)) {
            return true;
        }
        return denyIfLocked(player, locked, actionPrefix + typeId);
    }

    private static boolean denyIfLocked(
            @Nullable Player player,
            @Nullable StageGateDeclaration locked,
            String cooldownKey
    ) {
        if (locked == null) {
            return true;
        }
        notifyLockedRule(player, locked, cooldownKey);
        return false;
    }

    private static String formatStageLabel(String stage) {
        StageDefinition def = StageDomainOwner.activeStore().definition(stage);
        return def != null && !def.displayName().isBlank() ? def.displayName() : stage;
    }

    private static boolean checkEnchantmentComponent(
            @Nullable Player player,
            ItemEnchantments enchantments,
            CompiledStageGateSnapshot snapshot,
            StageViews views
    ) {
        if (enchantments == null || enchantments.isEmpty()) {
            return true;
        }
        for (Holder<Enchantment> holder : enchantments.keySet()) {
            int level = enchantments.getLevel(holder);
            if (level <= 0) {
                continue;
            }
            if (!allowUseEnchantment(player, holder, level, snapshot, views)) return false;
        }
        return true;
    }

    private static @Nullable NekoId blockId(@Nullable BlockState state) {
        if (state == null) {
            return null;
        }
        Identifier key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return key != null ? MinecraftStageRegistryAccess.fromMcId(key) : null;
    }

    private static @Nullable NekoId entityTypeId(@Nullable Entity entity) {
        if (entity == null) {
            return null;
        }
        Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return key != null ? MinecraftStageRegistryAccess.fromMcId(key) : null;
    }

    private static @Nullable Integer extractCropAge(@Nullable BlockState state) {
        if (state == null) {
            return null;
        }
        Property<?> property = state.getBlock().getStateDefinition().getProperty("age");
        if (property instanceof IntegerProperty ageProperty && state.hasProperty(ageProperty)) {
            return state.getValue(ageProperty);
        }
        return null;
    }

    private static @Nullable NekoId resolveMenuId(AbstractContainerMenu menu) {
        MenuType<?> menuType;
        try {
            menuType = menu.getType();
        } catch (UnsupportedOperationException unregistered) {
            return null;
        }
        if (menuType == null) {
            return null;
        }
        Identifier key = BuiltInRegistries.MENU.getKey(menuType);
        return key != null ? MinecraftStageRegistryAccess.fromMcId(key) : null;
    }

    private static @Nullable Item resolveReplacementItem(@Nullable NekoId replacementId) {
        Identifier mcId = MinecraftStageRegistryAccess.toMcIdOrNull(replacementId);
        if (mcId == null) {
            return null;
        }
        return BuiltInRegistries.ITEM.getOptional(mcId).orElse(null);
    }

    private record CooldownKey(UUID playerUuid, String actionKey) {
    }
}
