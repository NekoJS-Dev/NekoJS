package com.tkisor.nekojs.core.stage.gate;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.api.stage.StageScope;
import com.tkisor.nekojs.api.stage.gate.RegionShape;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.BlockGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.ContainerGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.DimensionGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EffectGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EnchantGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.EntityGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.ItemGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.LootGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.RecipeGate;
import com.tkisor.nekojs.api.stage.gate.StageGateDeclaration.RegionGate;
import com.tkisor.nekojs.core.stage.gate.StageRegistryAccess.RecipeDescriptor;
import com.tkisor.nekojs.core.stage.gate.TargetRuleIndex.IndexedRule;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/// Immutable, pre-compiled O(1) stage gate index built from declarative `StageGateDeclaration`
/// rules, whitelisted container menu IDs, and inline recipe stage registrations.
///
/// Rules are deterministically ordered by `priority` descending, then declaration order ascending.
/// Higher-priority rules override lower-priority rules for any matching target: only rules at the
/// highest matching priority tier govern whether a target action is permitted.
public final class CompiledStageGateSnapshot {

    /// Decision returned by `filterLootItem` when evaluating loot drops.
    public record LootDecision(boolean allowed, @Nullable NekoId replacementItem) {
        /// Shared constant allowing a loot item to drop unmodified.
        public static final LootDecision ALLOW = new LootDecision(true, null);

        /// Creates a blocked loot decision with an optional replacement item.
        public static LootDecision deny(@Nullable NekoId replacementItem) {
            return new LootDecision(false, replacementItem);
        }
    }

    /// Winning recipe lock returned by `lockedRecipeRule`.
    public record RecipeLock(String stage, @Nullable RecipeGate declaration) {
    }

    record WireItemRule(String stage, StageScope scope, boolean showInViewer, String lockedName) {
    }

    record WireItemEntry(NekoId itemId, List<WireItemRule> winningRules, List<String> requiredStages) {
    }

    record WireRecipeRule(String stage, StageScope scope) {
    }

    record WireRecipeEntry(NekoId recipeId, List<WireRecipeRule> winningHiddenRules) {
        boolean isHidden(StageReadView playerStages, StageReadView serverStages) {
            for (WireRecipeRule rule : winningHiddenRules) {
                if (!isUnlocked(rule.stage(), rule.scope(), playerStages, serverStages)) {
                    return true;
                }
            }
            return false;
        }
    }

    private record CompiledRecipeRule(
            int priority,
            int order,
            String stage,
            StageScope scope,
            boolean showInViewer,
            @Nullable RecipeGate declaration
    ) {
    }

    private record RecipeTier(List<CompiledRecipeRule> rules, List<WireRecipeRule> hiddenRules) {
        private static final RecipeTier EMPTY = new RecipeTier(List.of(), List.of());

        @Nullable RecipeLock lock(StageReadView playerStages, StageReadView serverStages) {
            for (CompiledRecipeRule rule : rules) {
                if (!isUnlocked(rule.stage(), rule.scope(), playerStages, serverStages)) {
                    return new RecipeLock(rule.stage(), rule.declaration());
                }
            }
            return null;
        }
    }

    private record IndexedRecipe(@Nullable NekoId type, @Nullable NekoId output, RecipeTier tier) {
    }

    private record RegionCellBounds(int minX, int maxX, int minZ, int maxZ) {
        private static final int WIDTH = 64;

        static @Nullable RegionCellBounds of(RegionShape shape) {
            if (!cellCoordinateFits(shape.minX()) || !cellCoordinateFits(shape.maxX())
                    || !cellCoordinateFits(shape.minZ()) || !cellCoordinateFits(shape.maxZ())) {
                return null;
            }
            return new RegionCellBounds(cell(shape.minX()), cell(shape.maxX()), cell(shape.minZ()), cell(shape.maxZ()));
        }

        long area() {
            long width = (long) maxX - minX + 1;
            long depth = (long) maxZ - minZ + 1;
            return width > 4096 || depth > 4096 ? Long.MAX_VALUE : width * depth;
        }

        static boolean cellCoordinateFits(double coordinate) {
            double value = Math.floor(coordinate / WIDTH);
            return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
        }

        static int cell(double coordinate) {
            return (int) Math.floor(coordinate / WIDTH);
        }

        static long key(int x, int z) {
            return ((long) x << 32) | (z & 0xffffffffL);
        }
    }

    private record RegionBuckets(
            Map<Long, List<IndexedRule<RegionGate>>> byCell,
            List<IndexedRule<RegionGate>> large
    ) {
        static RegionBuckets compile(NekoId dimension, List<IndexedRule<RegionGate>> rules) {
            Map<Long, List<IndexedRule<RegionGate>>> cells = new HashMap<>();
            List<IndexedRule<RegionGate>> large = new ArrayList<>();
            long remaining = 65536;
            for (IndexedRule<RegionGate> rule : rules) {
                var bounds = new ArrayList<RegionCellBounds>();
                long area = 0;
                for (RegionShape shape : rule.rule().shapes()) {
                    if (!dimension.equals(shape.dimension())) {
                        continue;
                    }
                    var range = RegionCellBounds.of(shape);
                    long available = Math.min(4096 - area, remaining - area);
                    if (range == null || range.area() > available) {
                        area = -1;
                        break;
                    }
                    bounds.add(range);
                    area += range.area();
                }
                if (area < 0) {
                    large.add(rule);
                    continue;
                }
                remaining -= area;
                for (RegionCellBounds range : bounds) {
                    for (long x = range.minX(); x <= range.maxX(); x++) {
                        for (long z = range.minZ(); z <= range.maxZ(); z++) {
                            TargetRuleIndex.addToList(cells, RegionCellBounds.key((int) x, (int) z), rule);
                        }
                    }
                }
            }
            return new RegionBuckets(
                    TargetRuleIndex.freezeMap(cells, IndexedRule.COMPARATOR, TargetRuleIndex::deduplicateByOrder),
                    List.copyOf(large)
            );
        }

        List<IndexedRule<RegionGate>> at(double x, double z) {
            if (!RegionCellBounds.cellCoordinateFits(x) || !RegionCellBounds.cellCoordinateFits(z)) {
                return List.of();
            }
            return byCell.getOrDefault(
                    RegionCellBounds.key(RegionCellBounds.cell(x), RegionCellBounds.cell(z)),
                    List.of()
            );
        }
    }

    private static final Comparator<CompiledRecipeRule> RECIPE_RULE_COMPARATOR = Comparator
            .comparingInt(CompiledRecipeRule::priority).reversed()
            .thenComparingInt(CompiledRecipeRule::order);

    private static final Comparator<NekoId> NEKO_ID_COMPARATOR = Comparator.comparing(NekoId::toString);

    /// Empty gate snapshot where all actions are allowed and nothing is hidden.
    public static final CompiledStageGateSnapshot EMPTY = compile(
            List.of(),
            Set.of(),
            Map.of(),
            StageRegistryAccess.PERMISSIVE
    );

    private final List<StageGateDeclaration> rawDeclarations;
    private final List<StageGateDeclaration> sortedDeclarations;
    private final Map<NekoId, StageGateDeclaration> declarationsById;
    private final Set<NekoId> whitelistedContainers;
    private final Map<NekoId, Set<Integer>> whitelistedContainerSlots;
    private final Map<NekoId, InlineRecipeStageRegistry.InlineEntry> inlineRecipes;
    private final StageRegistryAccess registries;

    // Unified O(1) target indices
    private final TargetRuleIndex<ItemGate> itemRules;
    private final Set<NekoId> viewerCandidateItems;
    private final TargetRuleIndex<BlockGate> blockRules;
    private final TargetRuleIndex<ContainerGate> containerRules;
    private final TargetRuleIndex<DimensionGate> dimensionRules;
    private final TargetRuleIndex<EntityGate> entityRules;
    private final TargetRuleIndex<EffectGate> effectRules;
    private final TargetRuleIndex<EnchantGate> enchantRules;

    // Recipe, spatial region, and loot indices
    private final Map<NekoId, List<CompiledRecipeRule>> recipeRulesById;
    private final Map<String, List<CompiledRecipeRule>> recipeRulesByNamespace;
    private final Map<NekoId, List<CompiledRecipeRule>> recipeRulesByType;
    private final Map<NekoId, List<CompiledRecipeRule>> recipeRulesByOutputItem;
    private final Map<NekoId, IndexedRecipe> indexedRecipes;
    private final List<WireRecipeEntry> clientRecipeEntries;

    private final Map<NekoId, RegionBuckets> regionRulesByDimension;
    private final Map<NekoId, List<IndexedRule<LootGate>>> lootRulesByItem;
    private final List<IndexedRule<LootGate>> wildcardItemLootRules;

    /// Compiles an immutable O(1) stage gate lookup snapshot.
    public CompiledStageGateSnapshot(
            List<StageGateDeclaration> declarations,
            Set<NekoId> whitelistedContainers,
            Map<NekoId, InlineRecipeStageRegistry.InlineEntry> inlineRecipes,
            StageRegistryAccess registries
    ) {
        this(declarations, whitelistedContainers, Map.of(), inlineRecipes, registries);
    }

    /// Compiles an immutable O(1) stage gate lookup snapshot including whitelisted container slots.
    public CompiledStageGateSnapshot(
            List<StageGateDeclaration> declarations,
            Set<NekoId> whitelistedContainers,
            Map<NekoId, Set<Integer>> whitelistedContainerSlots,
            Map<NekoId, InlineRecipeStageRegistry.InlineEntry> inlineRecipes,
            StageRegistryAccess registries
    ) {
        this.rawDeclarations = declarations == null ? List.of() : List.copyOf(declarations);
        this.whitelistedContainers = whitelistedContainers == null || whitelistedContainers.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(whitelistedContainers));
        if (whitelistedContainerSlots == null || whitelistedContainerSlots.isEmpty()) {
            this.whitelistedContainerSlots = Map.of();
        } else {
            Map<NekoId, Set<Integer>> copied = new LinkedHashMap<>();
            whitelistedContainerSlots.forEach((id, slots) -> copied.put(
                    id, Collections.unmodifiableSet(new LinkedHashSet<>(slots))));
            this.whitelistedContainerSlots = Collections.unmodifiableMap(copied);
        }
        this.inlineRecipes = inlineRecipes == null || inlineRecipes.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(inlineRecipes));
        this.registries = Objects.requireNonNull(registries, "registries");

        Map<NekoId, StageGateDeclaration> byRuleId = new LinkedHashMap<>(this.rawDeclarations.size());
        List<IndexedRule<StageGateDeclaration>> allIndexed = new ArrayList<>(this.rawDeclarations.size());

        TargetRuleIndex.Builder<ItemGate> itemBuilder = TargetRuleIndex.builder();
        Set<NekoId> viewerItems = new LinkedHashSet<>();
        TargetRuleIndex.Builder<BlockGate> blockBuilder = TargetRuleIndex.builder();
        TargetRuleIndex.Builder<ContainerGate> containerBuilder = TargetRuleIndex.builder();
        TargetRuleIndex.Builder<DimensionGate> dimensionBuilder = TargetRuleIndex.builder();
        TargetRuleIndex.Builder<EntityGate> entityBuilder = TargetRuleIndex.builder();
        TargetRuleIndex.Builder<EffectGate> effectBuilder = TargetRuleIndex.builder();
        TargetRuleIndex.Builder<EnchantGate> enchantBuilder = TargetRuleIndex.builder();

        Map<NekoId, List<CompiledRecipeRule>> recById = new HashMap<>();
        Map<String, List<CompiledRecipeRule>> recByNs = new HashMap<>();
        Map<NekoId, List<CompiledRecipeRule>> recByType = new HashMap<>();
        Map<NekoId, List<CompiledRecipeRule>> recByOut = new HashMap<>();

        Map<NekoId, List<IndexedRule<RegionGate>>> regByDim = new HashMap<>();
        Map<NekoId, List<IndexedRule<LootGate>>> lootByItem = new HashMap<>();
        List<IndexedRule<LootGate>> wildcardLoot = new ArrayList<>();

        for (int order = 0; order < this.rawDeclarations.size(); order++) {
            StageGateDeclaration decl = this.rawDeclarations.get(order);
            byRuleId.put(decl.id(), decl);
            allIndexed.add(new IndexedRule<>(decl.priority(), order, decl));

            switch (decl) {
                case ItemGate itemGate -> {
                    Set<NekoId> expanded = itemBuilder.addWithSelectors(
                            itemGate, order, itemGate.items(), itemGate.tags(), itemGate.namespaces(),
                            this.registries::expandItemTag, this.registries::itemsInNamespace);
                    if (!itemGate.showInViewer()) {
                        viewerItems.addAll(expanded);
                    }
                }
                case BlockGate blockGate -> blockBuilder.addWithSelectors(
                        blockGate, order, blockGate.blocks(), blockGate.tags(), blockGate.namespaces(),
                        this.registries::expandBlockTag, this.registries::blocksInNamespace);
                case RecipeGate recipeGate ->
                        indexRecipeGate(recipeGate, order, recById, recByNs, recByType, recByOut);
                case ContainerGate containerGate ->
                        containerBuilder.addExact(containerGate, order, containerGate.menus());
                case DimensionGate dimensionGate ->
                        dimensionBuilder.addExact(dimensionGate, order, dimensionGate.dimensions());
                case RegionGate regionGate -> {
                    IndexedRule<RegionGate> entry = new IndexedRule<>(regionGate.priority(), order, regionGate);
                    Set<NekoId> seenDims = new LinkedHashSet<>();
                    for (RegionShape shape : regionGate.shapes()) {
                        if (seenDims.add(shape.dimension())) {
                            TargetRuleIndex.addToList(regByDim, shape.dimension(), entry);
                        }
                    }
                }
                case EntityGate entityGate -> entityBuilder.addWithSelectors(
                        entityGate, order, entityGate.entityTypes(), entityGate.tags(), entityGate.namespaces(),
                        this.registries::expandEntityTypeTag, this.registries::entitiesInNamespace);
                case EffectGate effectGate ->
                        effectBuilder.addExact(effectGate, order, effectGate.effects());
                case EnchantGate enchantGate ->
                        enchantBuilder.addExact(enchantGate, order, enchantGate.enchants());
                case LootGate lootGate -> indexLootGate(lootGate, order, lootByItem, wildcardLoot);
            }
        }

        // Merge inline recipe stage entries after declarative rules at default priority 0.
        int inlineOrder = this.rawDeclarations.size();
        for (InlineRecipeStageRegistry.InlineEntry inline : this.inlineRecipes.values()) {
            CompiledRecipeRule rule = new CompiledRecipeRule(
                    0, inlineOrder++, inline.stage(), inline.scope(), false, null);
            TargetRuleIndex.addToList(recById, inline.recipeId(), rule);
        }

        allIndexed.sort(IndexedRule.COMPARATOR);
        List<StageGateDeclaration> sortedDecls = new ArrayList<>(allIndexed.size());
        for (IndexedRule<StageGateDeclaration> entry : allIndexed) {
            sortedDecls.add(entry.rule());
        }

        this.sortedDeclarations = Collections.unmodifiableList(sortedDecls);
        this.declarationsById = Collections.unmodifiableMap(byRuleId);

        this.itemRules = itemBuilder.build();
        this.viewerCandidateItems = Collections.unmodifiableSet(viewerItems);
        this.blockRules = blockBuilder.build();
        this.containerRules = containerBuilder.build();
        this.dimensionRules = dimensionBuilder.build();
        this.entityRules = entityBuilder.build();
        this.effectRules = effectBuilder.build();
        this.enchantRules = enchantBuilder.build();

        this.recipeRulesById = TargetRuleIndex.freezeMap(recById, RECIPE_RULE_COMPARATOR, null);
        this.recipeRulesByNamespace = TargetRuleIndex.freezeMap(recByNs, RECIPE_RULE_COMPARATOR, null);
        this.recipeRulesByType = TargetRuleIndex.freezeMap(recByType, RECIPE_RULE_COMPARATOR, null);
        this.recipeRulesByOutputItem = TargetRuleIndex.freezeMap(recByOut, RECIPE_RULE_COMPARATOR, null);
        this.indexedRecipes = indexRecipes();
        this.clientRecipeEntries = indexedRecipes.entrySet().stream()
                .filter(entry -> !entry.getValue().tier().hiddenRules().isEmpty())
                .sorted(Map.Entry.comparingByKey(NEKO_ID_COMPARATOR))
                .map(entry -> new WireRecipeEntry(entry.getKey(), entry.getValue().tier().hiddenRules()))
                .toList();

        Map<NekoId, RegionBuckets> regionBuckets = new HashMap<>();
        TargetRuleIndex.freezeMap(regByDim, IndexedRule.COMPARATOR, TargetRuleIndex::deduplicateByOrder)
                .forEach((dimension, rules) -> regionBuckets.put(dimension, RegionBuckets.compile(dimension, rules)));
        this.regionRulesByDimension = Map.copyOf(regionBuckets);

        wildcardLoot.sort(IndexedRule.COMPARATOR);
        this.wildcardItemLootRules = List.copyOf(wildcardLoot);
        this.lootRulesByItem = TargetRuleIndex.freezeMap(lootByItem, IndexedRule.COMPARATOR, null);
    }

    /// Static factory building an immutable `CompiledStageGateSnapshot`.
    public static CompiledStageGateSnapshot compile(
            List<StageGateDeclaration> declarations,
            Set<NekoId> whitelistedContainers,
            Map<NekoId, InlineRecipeStageRegistry.InlineEntry> inlineRecipes,
            StageRegistryAccess registries
    ) {
        return new CompiledStageGateSnapshot(declarations, whitelistedContainers, inlineRecipes, registries);
    }

    /// Static factory building an immutable `CompiledStageGateSnapshot` with container slot whitelists.
    public static CompiledStageGateSnapshot compile(
            List<StageGateDeclaration> declarations,
            Set<NekoId> whitelistedContainers,
            Map<NekoId, Set<Integer>> whitelistedContainerSlots,
            Map<NekoId, InlineRecipeStageRegistry.InlineEntry> inlineRecipes,
            StageRegistryAccess registries
    ) {
        return new CompiledStageGateSnapshot(
                declarations, whitelistedContainers, whitelistedContainerSlots, inlineRecipes, registries);
    }

    /// Returns a new immutable snapshot preserving declarative rules, whitelisted containers,
    /// and registry access while merging updated inline recipe gates.
    public CompiledStageGateSnapshot withInlineRecipes(
            Map<NekoId, InlineRecipeStageRegistry.InlineEntry> updatedInlineRecipes
    ) {
        return withInlineRecipes(updatedInlineRecipes, this.registries);
    }

    /// Returns a new immutable snapshot merging updated inline recipe gates with `registryAccess`.
    public CompiledStageGateSnapshot withInlineRecipes(
            Map<NekoId, InlineRecipeStageRegistry.InlineEntry> updatedInlineRecipes,
            StageRegistryAccess registryAccess
    ) {
        return new CompiledStageGateSnapshot(
                this.rawDeclarations,
                this.whitelistedContainers,
                this.whitelistedContainerSlots,
                updatedInlineRecipes,
                registryAccess
        );
    }

    boolean hasInlineRecipeEntries(Map<NekoId, InlineRecipeStageRegistry.InlineEntry> entries) {
        return inlineRecipes.equals(entries);
    }

    /// Returns `true` when `slot` in container menu `menuId` is explicitly whitelisted.
    public boolean isContainerSlotWhitelisted(NekoId menuId, int slot) {
        Objects.requireNonNull(menuId, "menuId");
        Set<Integer> slots = whitelistedContainerSlots.get(menuId);
        return slots != null && slots.contains(slot);
    }

    /// Returns an unmodifiable set of whitelisted container menu IDs.
    public Set<NekoId> whitelistedContainers() {
        return whitelistedContainers;
    }

    /// Returns an unmodifiable map of inline recipe stage entries merged into this snapshot.
    public Map<NekoId, InlineRecipeStageRegistry.InlineEntry> inlineRecipes() {
        return inlineRecipes;
    }

    // ---- Item queries ----

    /// Checks whether right-click using `itemId` is allowed.
    public boolean canUseItem(NekoId itemId, StageReadView playerStages, StageReadView serverStages) {
        return itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::allowUse);
    }

    /// Checks whether picking up `itemId` from the world is allowed.
    public boolean canPickUpItem(NekoId itemId, StageReadView playerStages, StageReadView serverStages) {
        return itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::allowPickup);
    }

    /// Checks whether dropping `itemId` is allowed.
    public boolean canDropItem(NekoId itemId, StageReadView playerStages, StageReadView serverStages) {
        return itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::allowDrop);
    }

    /// Checks whether equipping `itemId` in armor or offhand slots is allowed.
    public boolean canEquipItem(NekoId itemId, StageReadView playerStages, StageReadView serverStages) {
        return itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::allowEquip);
    }

    /// Checks whether attacking with `itemId` is allowed.
    public boolean canAttackWithItem(NekoId itemId, StageReadView playerStages, StageReadView serverStages) {
        return itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::allowAttack);
    }

    /// Checks whether holding `itemId` in player inventory slots is allowed.
    public boolean canStoreInInventory(NekoId itemId, StageReadView playerStages, StageReadView serverStages) {
        return itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::allowInventoryStorage);
    }

    /// Checks whether storing or transferring `itemId` inside `menuId` is allowed.
    /// Whitelisted container menu types always permit storage regardless of stage state.
    public boolean canStoreInContainer(
            NekoId itemId,
            @Nullable NekoId menuId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        if (menuId != null && whitelistedContainers.contains(menuId)) {
            return true;
        }
        return itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::allowContainerStorage);
    }

    /// Checks whether `itemId` should be hidden in client recipe viewers.
    public boolean isItemHiddenInViewer(NekoId itemId, StageReadView playerStages, StageReadView serverStages) {
        return !itemRules.isAllowed(itemId, playerStages, serverStages, ItemGate::showInViewer);
    }

    /// Returns the primary winning `ItemGate` currently locking `itemId`, or `null` if unlocked.
    public @Nullable ItemGate lockedItemRule(
            NekoId itemId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return itemRules.firstDenied(itemId, playerStages, serverStages, null);
    }

    /// Returns the highest-priority locked `ItemGate` matching `itemId` where `actionAllowed`
    /// returns `false`, or `null` if none deny the action.
    public @Nullable ItemGate deniedItemRule(
            NekoId itemId,
            StageReadView playerStages,
            StageReadView serverStages,
            Predicate<ItemGate> actionAllowed
    ) {
        return itemRules.firstDenied(itemId, playerStages, serverStages, actionAllowed);
    }

    // ---- Block queries ----

    /// Checks whether breaking `blockId` (with optional `cropAge`) is allowed.
    public boolean canBreakBlock(
            NekoId blockId,
            @Nullable Integer cropAge,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return blockRules.isAllowed(
                blockId, cropAge, CompiledStageGateSnapshot::blockAppliesToAge,
                playerStages, serverStages, BlockGate::allowBreak);
    }

    /// Checks whether breaking `blockId` (non-crop) is allowed.
    public boolean canBreakBlock(NekoId blockId, StageReadView playerStages, StageReadView serverStages) {
        return canBreakBlock(blockId, null, playerStages, serverStages);
    }

    /// Checks whether placing `blockId` is allowed.
    public boolean canPlaceBlock(NekoId blockId, StageReadView playerStages, StageReadView serverStages) {
        return blockRules.isAllowed(
                blockId, 0, CompiledStageGateSnapshot::blockAppliesToAge,
                playerStages, serverStages, BlockGate::allowPlace);
    }

    /// Checks whether right-click interacting with `blockId` (with optional `cropAge`) is allowed.
    public boolean canInteractBlock(
            NekoId blockId,
            @Nullable Integer cropAge,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return blockRules.isAllowed(
                blockId, cropAge, CompiledStageGateSnapshot::blockAppliesToAge,
                playerStages, serverStages, BlockGate::allowInteract);
    }

    /// Checks whether right-click interacting with `blockId` (non-crop) is allowed.
    public boolean canInteractBlock(NekoId blockId, StageReadView playerStages, StageReadView serverStages) {
        return canInteractBlock(blockId, null, playerStages, serverStages);
    }

    /// Checks whether tool state modification (stripping, tilling, flattening) on `blockId` is allowed.
    public boolean canToolModifyBlock(NekoId blockId, StageReadView playerStages, StageReadView serverStages) {
        return blockRules.isAllowed(
                blockId, null, CompiledStageGateSnapshot::blockAppliesToAge,
                playerStages, serverStages, BlockGate::allowToolModify);
    }

    /// Returns the winning locked `BlockGate` for `blockId` and `cropAge`, or `null`.
    public @Nullable BlockGate lockedBlockRule(
            NekoId blockId,
            @Nullable Integer cropAge,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return blockRules.firstDenied(
                blockId, cropAge, CompiledStageGateSnapshot::blockAppliesToAge,
                playerStages, serverStages, null);
    }

    /// Returns the highest-priority locked `BlockGate` matching `blockId` and `cropAge` where
    /// `actionAllowed` returns `false`, or `null` if none deny the action.
    public @Nullable BlockGate deniedBlockRule(
            NekoId blockId,
            int cropAge,
            StageReadView playerStages,
            StageReadView serverStages,
            Predicate<BlockGate> actionAllowed
    ) {
        return blockRules.firstDeniedInt(
                blockId, cropAge, CompiledStageGateSnapshot::blockAppliesToAgeInt,
                playerStages, serverStages, actionAllowed);
    }

    // ---- Recipe & viewer queries ----

    /// Checks whether assembling or processing `recipeId` (with optional `recipeTypeId` and
    /// `outputItemId`) is allowed.
    public boolean canAssembleRecipe(
            NekoId recipeId,
            @Nullable NekoId recipeTypeId,
            @Nullable NekoId outputItemId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return lockedRecipeRule(recipeId, recipeTypeId, outputItemId, playerStages, serverStages) == null;
    }

    /// Returns the winning `RecipeLock` for `recipeId`, or `null` if unlocked.
    public @Nullable RecipeLock lockedRecipeRule(
            NekoId recipeId,
            @Nullable NekoId recipeTypeId,
            @Nullable NekoId outputItemId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        Objects.requireNonNull(recipeId, "recipeId");
        IndexedRecipe indexed = indexedRecipes.get(recipeId);
        if (indexed != null
                && (recipeRulesByType.isEmpty() || recipeTypeId == null || recipeTypeId.equals(indexed.type()))
                && (recipeRulesByOutputItem.isEmpty() || outputItemId == null || outputItemId.equals(indexed.output()))) {
            return indexed.tier().lock(playerStages, serverStages);
        }
        return lockDynamicRecipe(
                recipeId,
                recipeTypeId == null && indexed != null ? indexed.type() : recipeTypeId,
                outputItemId == null && indexed != null ? indexed.output() : outputItemId,
                playerStages,
                serverStages
        );
    }

    /// Returns all explicit recipe IDs currently hidden from recipe viewers for the given stage state.
    public Set<NekoId> hiddenRecipeIds(StageReadView playerStages, StageReadView serverStages) {
        Set<NekoId> hidden = new LinkedHashSet<>();
        for (WireRecipeEntry entry : exportClientRecipeEntries()) {
            if (entry.isHidden(playerStages, serverStages)) {
                hidden.add(entry.recipeId());
            }
        }
        return hidden.isEmpty() ? Set.of() : Collections.unmodifiableSet(hidden);
    }

    /// Returns all known item IDs currently hidden from recipe viewers for the given stage state.
    public Set<NekoId> hiddenViewerItems(StageReadView playerStages, StageReadView serverStages) {
        if (viewerCandidateItems.isEmpty()) {
            return Set.of();
        }
        Set<NekoId> hidden = new LinkedHashSet<>();
        for (NekoId itemId : viewerCandidateItems) {
            if (isItemHiddenInViewer(itemId, playerStages, serverStages)) {
                hidden.add(itemId);
            }
        }
        return hidden.isEmpty() ? Set.of() : Collections.unmodifiableSet(hidden);
    }

    // ---- Container & dimension queries ----

    /// Checks whether opening container menu type `menuId` is allowed.
    public boolean canOpenContainer(NekoId menuId, StageReadView playerStages, StageReadView serverStages) {
        return containerRules.isAllowed(menuId, playerStages, serverStages, null);
    }

    /// Returns the winning locked `ContainerGate` for `menuId`, or `null`.
    public @Nullable ContainerGate lockedContainerRule(
            NekoId menuId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return containerRules.firstDenied(menuId, playerStages, serverStages, null);
    }

    /// Checks whether entering or remaining in `dimensionId` is allowed.
    public boolean canEnterDimension(NekoId dimensionId, StageReadView playerStages, StageReadView serverStages) {
        return dimensionRules.isAllowed(dimensionId, playerStages, serverStages, null);
    }

    /// Returns the winning locked `DimensionGate` for `dimensionId`, or `null`.
    public @Nullable DimensionGate lockedDimensionRule(
            NekoId dimensionId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return dimensionRules.firstDenied(dimensionId, playerStages, serverStages, null);
    }

    // ---- Region queries ----

    /// Returns `true` when at least one region gate is indexed for `dimension`.
    public boolean hasRegionRules(NekoId dimension) {
        Objects.requireNonNull(dimension, "dimension");
        return regionRulesByDimension.containsKey(dimension);
    }

    /// Checks whether entering `(dim, x, y, z)` is allowed.
    public boolean canEnterRegion(
            NekoId dim,
            double x,
            double y,
            double z,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return deniedRegionRule(dim, x, y, z, playerStages, serverStages, RegionGate::allowEnter) == null;
    }

    /// Checks whether breaking blocks at `(dim, x, y, z)` is allowed.
    public boolean canBreakInRegion(
            NekoId dim,
            double x,
            double y,
            double z,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return deniedRegionRule(dim, x, y, z, playerStages, serverStages, RegionGate::allowBreak) == null;
    }

    /// Checks whether placing blocks at `(dim, x, y, z)` is allowed.
    public boolean canPlaceInRegion(
            NekoId dim,
            double x,
            double y,
            double z,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return deniedRegionRule(dim, x, y, z, playerStages, serverStages, RegionGate::allowPlace) == null;
    }

    /// Checks whether interacting at `(dim, x, y, z)` is allowed.
    public boolean canInteractInRegion(
            NekoId dim,
            double x,
            double y,
            double z,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return deniedRegionRule(dim, x, y, z, playerStages, serverStages, RegionGate::allowInteract) == null;
    }

    /// Returns the winning locked `RegionGate` containing `(dim, x, y, z)`, or `null`.
    public @Nullable RegionGate lockedRegionRule(
            NekoId dim,
            double x,
            double y,
            double z,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return deniedRegionRule(dim, x, y, z, playerStages, serverStages, null);
    }

    /// Returns the highest-priority denying `RegionGate` containing `(dim, x, y, z)`, or `null`.
    public @Nullable RegionGate deniedRegionRule(
            NekoId dim,
            double x,
            double y,
            double z,
            StageReadView playerStages,
            StageReadView serverStages,
            @Nullable Predicate<RegionGate> allowWhenLocked
    ) {
        Objects.requireNonNull(dim, "dim");
        RegionBuckets buckets = regionRulesByDimension.get(dim);
        if (buckets == null) {
            return null;
        }
        List<IndexedRule<RegionGate>> local = buckets.at(x, z);
        List<IndexedRule<RegionGate>> large = buckets.large();
        int i = 0;
        int j = 0;
        boolean hasTier = false;
        int tier = 0;
        while (i < local.size() || j < large.size()) {
            IndexedRule<RegionGate> entry = j >= large.size()
                    || (i < local.size() && IndexedRule.COMPARATOR.compare(local.get(i), large.get(j)) <= 0)
                    ? local.get(i++)
                    : large.get(j++);
            if (hasTier && entry.priority() < tier) {
                break;
            }
            RegionGate rule = entry.rule();
            if (!regionContains(rule, dim, x, y, z)) {
                continue;
            }
            if (!hasTier) {
                hasTier = true;
                tier = entry.priority();
            }
            if ((allowWhenLocked == null || !allowWhenLocked.test(rule))
                    && !isUnlocked(rule.stage(), rule.scope(), playerStages, serverStages)) {
                return rule;
            }
        }
        return null;
    }

    // ---- Entity, effect, enchant, and loot queries ----

    /// Checks whether attacking an entity of type `entityTypeId` is allowed.
    public boolean canAttackEntity(NekoId entityTypeId, StageReadView playerStages, StageReadView serverStages) {
        return entityRules.isAllowed(entityTypeId, playerStages, serverStages, EntityGate::allowAttack);
    }

    /// Checks whether right-click interacting with an entity of type `entityTypeId` is allowed.
    public boolean canInteractEntity(NekoId entityTypeId, StageReadView playerStages, StageReadView serverStages) {
        return entityRules.isAllowed(entityTypeId, playerStages, serverStages, EntityGate::allowInteract);
    }

    /// Checks whether mounting/riding an entity of type `entityTypeId` is allowed.
    public boolean canMountEntity(NekoId entityTypeId, StageReadView playerStages, StageReadView serverStages) {
        return entityRules.isAllowed(entityTypeId, playerStages, serverStages, EntityGate::allowMount);
    }

    /// Returns the winning locked `EntityGate` for `entityTypeId`, or `null`.
    public @Nullable EntityGate lockedEntityRule(
            NekoId entityTypeId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return entityRules.firstDenied(entityTypeId, playerStages, serverStages, null);
    }

    /// Returns the highest-priority locked `EntityGate` matching `entityTypeId` where
    /// `actionAllowed` returns `false`, or `null` if none deny the action.
    public @Nullable EntityGate deniedEntityRule(
            NekoId entityTypeId,
            StageReadView playerStages,
            StageReadView serverStages,
            Predicate<EntityGate> actionAllowed
    ) {
        return entityRules.firstDenied(entityTypeId, playerStages, serverStages, actionAllowed);
    }

    /// Checks whether applying or retaining mob effect `effectId` is allowed.
    public boolean canApplyEffect(NekoId effectId, StageReadView playerStages, StageReadView serverStages) {
        return effectRules.isAllowed(effectId, playerStages, serverStages, null);
    }

    /// Returns the winning locked `EffectGate` for `effectId`, or `null`.
    public @Nullable EffectGate lockedEffectRule(
            NekoId effectId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return effectRules.firstDenied(effectId, playerStages, serverStages, null);
    }

    /// Checks whether using or applying enchantment `enchantId` at `level` is allowed.
    public boolean canUseEnchantment(
            NekoId enchantId,
            int level,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        return lockedEnchantmentRule(enchantId, level, playerStages, serverStages) == null;
    }

    /// Returns the winning locked `EnchantGate` for `enchantId` at `level`, or `null`.
    public @Nullable EnchantGate lockedEnchantmentRule(
            NekoId enchantId,
            int level,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        Objects.requireNonNull(enchantId, "enchantId");
        if (level <= 0) {
            return null;
        }
        return enchantRules.firstDeniedInt(
                enchantId, level, CompiledStageGateSnapshot::enchantAppliesToLevel,
                playerStages, serverStages, null);
    }

    /// Evaluates whether dropped loot item `itemId` (originating from optional `lootTableId` and
    /// `sourceEntityTypeId`) is allowed, removed, or replaced.
    public LootDecision filterLootItem(
            NekoId itemId,
            @Nullable NekoId lootTableId,
            @Nullable NekoId sourceEntityTypeId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        LootGate locked = lockedLootRule(itemId, lootTableId, sourceEntityTypeId, playerStages, serverStages);
        return locked == null ? LootDecision.ALLOW : LootDecision.deny(locked.replacementItem());
    }

    /// Returns the winning locked `LootGate` for `itemId` and origin context, or `null`.
    public @Nullable LootGate lockedLootRule(
            NekoId itemId,
            @Nullable NekoId lootTableId,
            @Nullable NekoId sourceEntityTypeId,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        Objects.requireNonNull(itemId, "itemId");
        List<IndexedRule<LootGate>> byItem = lootRulesByItem.getOrDefault(itemId, List.of());
        List<IndexedRule<LootGate>> wildcard = wildcardItemLootRules;
        if (byItem.isEmpty() && wildcard.isEmpty()) {
            return null;
        }

        int i = 0;
        int j = 0;
        boolean hasTier = false;
        int tier = 0;
        while (i < byItem.size() || j < wildcard.size()) {
            IndexedRule<LootGate> entry = j >= wildcard.size()
                    || (i < byItem.size() && IndexedRule.COMPARATOR.compare(byItem.get(i), wildcard.get(j)) <= 0)
                    ? byItem.get(i++)
                    : wildcard.get(j++);
            if (hasTier && entry.priority() < tier) {
                break;
            }
            LootGate rule = entry.rule();
            if (!lootRuleMatchesOrigin(rule, lootTableId, sourceEntityTypeId)) {
                continue;
            }
            if (!hasTier) {
                hasTier = true;
                tier = entry.priority();
            }
            if (!isUnlocked(rule.stage(), rule.scope(), playerStages, serverStages)) {
                return rule;
            }
        }
        return null;
    }

    // ---- Inspection helpers (/nekojs stages hand & /nekojs stages inspect) ----

    /// Returns all `ItemGate` rules matching `itemId`, sorted by `priority` descending then
    /// declaration order ascending.
    public List<ItemGate> matchingItemRules(NekoId itemId) {
        return itemRules.matchingRules(itemId);
    }

    /// Returns all compiled declarations sorted by `priority` descending, then declaration order.
    public List<StageGateDeclaration> allDeclarations() {
        return sortedDeclarations;
    }

    /// Finds a declaration by its unique rule `id`, or `null` if absent.
    public @Nullable StageGateDeclaration findDeclaration(NekoId ruleId) {
        Objects.requireNonNull(ruleId, "ruleId");
        return declarationsById.get(ruleId);
    }

    /// Returns the distinct stage names required by the winning-priority item and output-recipe
    /// rules matching `itemId`, preserving deterministic priority and declaration order.
    public List<String> requiredStagesForItem(NekoId itemId) {
        Objects.requireNonNull(itemId, "itemId");
        Set<String> stages = new LinkedHashSet<>();

        List<IndexedRule<ItemGate>> mergedItems = itemRules.rulesFor(itemId);
        if (!isEmpty(mergedItems)) {
            int topItemPriority = mergedItems.getFirst().priority();
            for (IndexedRule<ItemGate> entry : mergedItems) {
                if (entry.priority() < topItemPriority) {
                    break;
                }
                stages.add(entry.rule().stage());
            }
        }

        appendOutputRecipeStages(itemId, stages);

        return stages.isEmpty() ? List.of() : List.copyOf(stages);
    }

    // ---- Package-private wire summary exporters for StageWireProtocol ----

    List<WireItemEntry> exportClientItemEntries() {
        Set<NekoId> allItems = new TreeSet<>(NEKO_ID_COMPARATOR);
        allItems.addAll(itemRules.exactIds());
        allItems.addAll(recipeRulesByOutputItem.keySet());
        if (allItems.isEmpty()) {
            return List.of();
        }

        List<WireItemEntry> entries = new ArrayList<>(allItems.size());
        for (NekoId itemId : allItems) {
            List<IndexedRule<ItemGate>> mergedItems = itemRules.rulesFor(itemId);
            List<WireItemRule> winningRules = new ArrayList<>();
            Set<String> requiredStages = new LinkedHashSet<>();
            if (!isEmpty(mergedItems)) {
                int topPriority = mergedItems.getFirst().priority();
                for (IndexedRule<ItemGate> entry : mergedItems) {
                    if (entry.priority() < topPriority) {
                        break;
                    }
                    ItemGate gate = entry.rule();
                    requiredStages.add(gate.stage());
                    if (!gate.showInViewer() || !gate.lockedName().isEmpty()) {
                        winningRules.add(new WireItemRule(
                                gate.stage(),
                                gate.scope(),
                                gate.showInViewer(),
                                gate.lockedName()
                        ));
                    }
                }
            }
            appendOutputRecipeStages(itemId, requiredStages);
            if (!winningRules.isEmpty() || !requiredStages.isEmpty()) {
                entries.add(new WireItemEntry(
                        itemId,
                        winningRules.isEmpty() ? List.of() : List.copyOf(winningRules),
                        requiredStages.isEmpty() ? List.of() : List.copyOf(requiredStages)
                ));
            }
        }
        return List.copyOf(entries);
    }

    private void appendOutputRecipeStages(NekoId itemId, Set<String> stages) {
        List<CompiledRecipeRule> outputRules = recipeRulesByOutputItem.get(itemId);
        if (!isEmpty(outputRules)) {
            int topRecipePriority = outputRules.getFirst().priority();
            for (CompiledRecipeRule rule : outputRules) {
                if (rule.priority() < topRecipePriority) {
                    break;
                }
                stages.add(rule.stage());
            }
        }
    }

    List<WireRecipeEntry> exportClientRecipeEntries() {
        return clientRecipeEntries;
    }

    // ---- Internal indexing helpers ----

    private Map<NekoId, IndexedRecipe> indexRecipes() {
        boolean broadSelectors = !recipeRulesByNamespace.isEmpty()
                || !recipeRulesByType.isEmpty()
                || !recipeRulesByOutputItem.isEmpty();
        if (!broadSelectors && recipeRulesById.isEmpty()) {
            return Map.of();
        }
        Map<NekoId, IndexedRecipe> recipes = new HashMap<>();
        for (RecipeDescriptor descriptor : registries.recipeDescriptors()) {
            NekoId id = descriptor.recipeId();
            if (broadSelectors || recipeRulesById.containsKey(id)) {
                NekoId type = descriptor.recipeTypeId();
                NekoId output = descriptor.outputItemId();
                recipes.put(id, new IndexedRecipe(type, output, compileRecipeTier(id, type, output)));
            }
        }
        for (NekoId id : recipeRulesById.keySet()) {
            recipes.computeIfAbsent(id, key -> new IndexedRecipe(null, null, compileRecipeTier(key, null, null)));
        }
        return Collections.unmodifiableMap(recipes);
    }

    private void indexRecipeGate(
            RecipeGate gate,
            int order,
            Map<NekoId, List<CompiledRecipeRule>> recById,
            Map<String, List<CompiledRecipeRule>> recByNs,
            Map<NekoId, List<CompiledRecipeRule>> recByType,
            Map<NekoId, List<CompiledRecipeRule>> recByOut
    ) {
        CompiledRecipeRule rule = new CompiledRecipeRule(
                gate.priority(), order, gate.stage(), gate.scope(), gate.showInViewer(), gate);
        for (NekoId recipeId : gate.recipeIds()) {
            TargetRuleIndex.addToList(recById, recipeId, rule);
        }
        for (String ns : gate.namespaces()) {
            TargetRuleIndex.addToList(recByNs, ns, rule);
        }
        for (NekoId typeId : gate.recipeTypes()) {
            TargetRuleIndex.addToList(recByType, typeId, rule);
        }
        Set<NekoId> expandedOutputs = new LinkedHashSet<>(gate.outputItems());
        for (NekoId tagId : gate.outputTags()) {
            expandedOutputs.addAll(registries.expandItemTag(tagId));
        }
        for (NekoId outId : expandedOutputs) {
            TargetRuleIndex.addToList(recByOut, outId, rule);
        }
    }

    private void indexLootGate(
            LootGate gate,
            int order,
            Map<NekoId, List<IndexedRule<LootGate>>> lootByItem,
            List<IndexedRule<LootGate>> wildcardLoot
    ) {
        IndexedRule<LootGate> entry = new IndexedRule<>(gate.priority(), order, gate);
        if (gate.items().isEmpty() && gate.tags().isEmpty()) {
            wildcardLoot.add(entry);
            return;
        }
        Set<NekoId> expandedItems = new LinkedHashSet<>(gate.items());
        for (NekoId tagId : gate.tags()) {
            expandedItems.addAll(registries.expandItemTag(tagId));
        }
        for (NekoId itemId : expandedItems) {
            TargetRuleIndex.addToList(lootByItem, itemId, entry);
        }
    }

    // ---- Internal O(1) evaluation helpers ----

    static boolean isUnlocked(
            String stage,
            StageScope scope,
            @Nullable StageReadView playerStages,
            @Nullable StageReadView serverStages
    ) {
        boolean playerHas = playerStages != null && playerStages.has(stage);
        boolean serverHas = serverStages != null && serverStages.has(stage);
        return scope.evaluate(playerHas, serverHas);
    }

    private static boolean blockAppliesToAge(BlockGate gate, @Nullable Integer cropAge) {
        return blockAppliesToAgeInt(gate, cropAge == null ? -1 : cropAge);
    }

    private static boolean blockAppliesToAgeInt(BlockGate gate, int cropAge) {
        Integer minAge = gate.minAge();
        if (minAge == null) {
            return true;
        }
        return cropAge < 0 ? minAge == 0 : cropAge >= minAge;
    }

    private static boolean enchantAppliesToLevel(EnchantGate gate, int level) {
        return level >= gate.minLevel();
    }

    private static boolean regionContains(RegionGate gate, NekoId dim, double x, double y, double z) {
        for (RegionShape shape : gate.shapes()) {
            if (shape.contains(dim, x, y, z)) {
                return true;
            }
        }
        return false;
    }

    private @Nullable RecipeLock lockDynamicRecipe(
            NekoId id,
            @Nullable NekoId type,
            @Nullable NekoId output,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        List<CompiledRecipeRule> byId = recipeRulesById.get(id);
        List<CompiledRecipeRule> byNamespace = recipeRulesByNamespace.isEmpty() ? null : recipeRulesByNamespace.get(id.namespace());
        List<CompiledRecipeRule> byType = type == null ? null : recipeRulesByType.get(type);
        List<CompiledRecipeRule> byOutput = output == null ? null : recipeRulesByOutputItem.get(output);
        int priority = maxRecipePriority(byId, byNamespace, byType, byOutput);
        if (priority == Integer.MIN_VALUE) {
            return null;
        }
        CompiledRecipeRule winner = earlierLockedRecipe(null, byId, priority, playerStages, serverStages);
        winner = earlierLockedRecipe(winner, byNamespace, priority, playerStages, serverStages);
        winner = earlierLockedRecipe(winner, byType, priority, playerStages, serverStages);
        winner = earlierLockedRecipe(winner, byOutput, priority, playerStages, serverStages);
        return winner == null ? null : new RecipeLock(winner.stage(), winner.declaration());
    }

    private RecipeTier compileRecipeTier(NekoId id, @Nullable NekoId type, @Nullable NekoId output) {
        List<CompiledRecipeRule> byId = recipeRulesById.get(id);
        List<CompiledRecipeRule> byNamespace = recipeRulesByNamespace.isEmpty() ? null : recipeRulesByNamespace.get(id.namespace());
        List<CompiledRecipeRule> byType = type == null ? null : recipeRulesByType.get(type);
        List<CompiledRecipeRule> byOutput = output == null ? null : recipeRulesByOutputItem.get(output);
        int priority = maxRecipePriority(byId, byNamespace, byType, byOutput);
        if (priority == Integer.MIN_VALUE) {
            return RecipeTier.EMPTY;
        }
        Map<Integer, CompiledRecipeRule> winning = new TreeMap<>();
        appendRecipeTier(byId, priority, winning);
        appendRecipeTier(byNamespace, priority, winning);
        appendRecipeTier(byType, priority, winning);
        appendRecipeTier(byOutput, priority, winning);
        List<CompiledRecipeRule> rules = List.copyOf(winning.values());
        List<WireRecipeRule> hidden = rules.stream()
                .filter(rule -> !rule.showInViewer())
                .map(rule -> new WireRecipeRule(rule.stage(), rule.scope()))
                .toList();
        return new RecipeTier(rules, hidden);
    }

    private static int maxRecipePriority(
            @Nullable List<CompiledRecipeRule> byId,
            @Nullable List<CompiledRecipeRule> byNamespace,
            @Nullable List<CompiledRecipeRule> byType,
            @Nullable List<CompiledRecipeRule> byOutput
    ) {
        return Math.max(
                Math.max(recipePriority(byId), recipePriority(byNamespace)),
                Math.max(recipePriority(byType), recipePriority(byOutput))
        );
    }

    private static int recipePriority(@Nullable List<CompiledRecipeRule> rules) {
        return isEmpty(rules) ? Integer.MIN_VALUE : rules.getFirst().priority();
    }

    private static @Nullable CompiledRecipeRule earlierLockedRecipe(
            @Nullable CompiledRecipeRule winner,
            @Nullable List<CompiledRecipeRule> rules,
            int priority,
            StageReadView playerStages,
            StageReadView serverStages
    ) {
        if (rules == null) {
            return winner;
        }
        for (CompiledRecipeRule rule : rules) {
            if (rule.priority() < priority || (winner != null && rule.order() >= winner.order())) {
                break;
            }
            if (!isUnlocked(rule.stage(), rule.scope(), playerStages, serverStages)) {
                return rule;
            }
        }
        return winner;
    }

    private static void appendRecipeTier(
            @Nullable List<CompiledRecipeRule> rules,
            int priority,
            Map<Integer, CompiledRecipeRule> winning
    ) {
        if (rules == null) {
            return;
        }
        for (CompiledRecipeRule rule : rules) {
            if (rule.priority() < priority) {
                break;
            }
            winning.putIfAbsent(rule.order(), rule);
        }
    }

    private static boolean lootRuleMatchesOrigin(
            LootGate gate,
            @Nullable NekoId lootTableId,
            @Nullable NekoId sourceEntityTypeId
    ) {
        if (!gate.fromLootTables().isEmpty()
                && (lootTableId == null || !gate.fromLootTables().contains(lootTableId))) {
            return false;
        }
        if (!gate.fromEntities().isEmpty()
                && (sourceEntityTypeId == null || !gate.fromEntities().contains(sourceEntityTypeId))) {
            return false;
        }
        return true;
    }

    private static boolean isEmpty(@Nullable List<?> list) {
        return list == null || list.isEmpty();
    }
}
