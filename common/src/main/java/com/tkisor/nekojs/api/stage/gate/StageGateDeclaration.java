package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageScope;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Sealed immutable declaration hierarchy for all stage gate rule kinds collected during
 * {@code StageEvents.gates}.
 */
@Doc("Immutable declaration model for a declarative stage gate rule.")
public sealed interface StageGateDeclaration permits
        StageGateDeclaration.ItemGate,
        StageGateDeclaration.BlockGate,
        StageGateDeclaration.RecipeGate,
        StageGateDeclaration.ContainerGate,
        StageGateDeclaration.DimensionGate,
        StageGateDeclaration.RegionGate,
        StageGateDeclaration.EntityGate,
        StageGateDeclaration.EffectGate,
        StageGateDeclaration.EnchantGate,
        StageGateDeclaration.LootGate {

    /** Unique rule identifier. */
    NekoId id();

    /** Required stage identifier. */
    String stage();

    /** Gate category discriminator. */
    StageGateKind kind();

    /** Rule evaluation priority (higher values win on specificity ties; defaults to {@code 0}). */
    int priority();

    /// Stage evaluation scope.
    StageScope scope();

    /** Optional custom feedback message shown when locked, or {@code ""} to use default feedback. */
    String lockedMessage();

    /**
     * Item stage gate declaration (covers both standard item gates and armor presets).
     */
    record ItemGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> items,
            Set<NekoId> tags,
            Set<String> namespaces,
            boolean allowInventoryStorage,
            boolean allowContainerStorage,
            boolean allowPickup,
            boolean allowDrop,
            boolean allowEquip,
            boolean allowAttack,
            boolean allowUse,
            boolean showInViewer,
            String lockedName
    ) implements StageGateDeclaration {
        public ItemGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            items = StageGateKind.immutableSet(items, "items", UnaryOperator.identity());
            tags = StageGateKind.immutableSet(tags, "tags", StageGateKind::normalizeTagId);
            namespaces = StageGateKind.immutableSet(namespaces, "namespaces", StageGateKind::validateNamespace);
            lockedName = Objects.requireNonNullElse(lockedName, "");
            StageGateKind.requireTarget(id, !items.isEmpty() || !tags.isEmpty() || !namespaces.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.ITEM;
        }
    }

    /**
     * Block and crop stage gate declaration.
     */
    record BlockGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> blocks,
            Set<NekoId> tags,
            Set<String> namespaces,
            boolean allowBreak,
            boolean allowPlace,
            boolean allowInteract,
            boolean allowToolModify,
            @Nullable Integer minAge
    ) implements StageGateDeclaration {
        public BlockGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            blocks = StageGateKind.immutableSet(blocks, "blocks", UnaryOperator.identity());
            tags = StageGateKind.immutableSet(tags, "tags", StageGateKind::normalizeTagId);
            namespaces = StageGateKind.immutableSet(namespaces, "namespaces", StageGateKind::validateNamespace);
            if (minAge != null && minAge < 0) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Stage gate '" + id + "' minAge cannot be negative: " + minAge);
            }
            StageGateKind.requireTarget(id, !blocks.isEmpty() || !tags.isEmpty() || !namespaces.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.BLOCK;
        }
    }

    /**
     * Recipe crafting/processing stage gate declaration.
     */
    record RecipeGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> recipeIds,
            Set<NekoId> outputItems,
            Set<NekoId> outputTags,
            Set<NekoId> recipeTypes,
            Set<String> namespaces,
            boolean showInViewer
    ) implements StageGateDeclaration {
        public RecipeGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            recipeIds = StageGateKind.immutableSet(recipeIds, "recipeIds", UnaryOperator.identity());
            outputItems = StageGateKind.immutableSet(outputItems, "outputItems", UnaryOperator.identity());
            outputTags = StageGateKind.immutableSet(outputTags, "outputTags", StageGateKind::normalizeTagId);
            recipeTypes = StageGateKind.immutableSet(recipeTypes, "recipeTypes", UnaryOperator.identity());
            namespaces = StageGateKind.immutableSet(namespaces, "namespaces", StageGateKind::validateNamespace);
            StageGateKind.requireTarget(
                    id,
                    !recipeIds.isEmpty()
                            || !outputItems.isEmpty()
                            || !outputTags.isEmpty()
                            || !recipeTypes.isEmpty()
                            || !namespaces.isEmpty()
            );
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.RECIPE;
        }
    }

    /**
     * Container menu stage gate declaration.
     */
    record ContainerGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> menus
    ) implements StageGateDeclaration {
        public ContainerGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            menus = StageGateKind.immutableSet(menus, "menus", UnaryOperator.identity());
            StageGateKind.requireTarget(id, !menus.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.CONTAINER;
        }
    }

    /**
     * Dimension entry/presence stage gate declaration.
     */
    record DimensionGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> dimensions
    ) implements StageGateDeclaration {
        public DimensionGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            dimensions = StageGateKind.immutableSet(dimensions, "dimensions", UnaryOperator.identity());
            StageGateKind.requireTarget(id, !dimensions.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.DIMENSION;
        }
    }

    /**
     * Spatial region stage gate declaration.
     */
    record RegionGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            List<RegionShape> shapes,
            boolean allowEnter,
            boolean allowBreak,
            boolean allowPlace,
            boolean allowInteract
    ) implements StageGateDeclaration {
        public RegionGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            if (shapes == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate shapes list cannot be null");
            }
            List<RegionShape> copy = new ArrayList<>(shapes.size());
            for (RegionShape shape : shapes) {
                if (shape == null) {
                    throw new IllegalArgumentException("[NEKO-4071] Stage gate shape entry cannot be null");
                }
                copy.add(shape);
            }
            shapes = Collections.unmodifiableList(copy);
            StageGateKind.requireTarget(id, !shapes.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.REGION;
        }
    }

    /**
     * Entity interaction/combat/mounting stage gate declaration.
     */
    record EntityGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> entityTypes,
            Set<NekoId> tags,
            Set<String> namespaces,
            boolean allowAttack,
            boolean allowInteract,
            boolean allowMount
    ) implements StageGateDeclaration {
        public EntityGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            entityTypes = StageGateKind.immutableSet(entityTypes, "entityTypes", UnaryOperator.identity());
            tags = StageGateKind.immutableSet(tags, "tags", StageGateKind::normalizeTagId);
            namespaces = StageGateKind.immutableSet(namespaces, "namespaces", StageGateKind::validateNamespace);
            StageGateKind.requireTarget(id, !entityTypes.isEmpty() || !tags.isEmpty() || !namespaces.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.ENTITY;
        }
    }

    /**
     * Mob effect application/retention stage gate declaration.
     */
    record EffectGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> effects
    ) implements StageGateDeclaration {
        public EffectGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            effects = StageGateKind.immutableSet(effects, "effects", UnaryOperator.identity());
            StageGateKind.requireTarget(id, !effects.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.EFFECT;
        }
    }

    /**
     * Enchantment usage/application stage gate declaration.
     */
    record EnchantGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> enchants,
            int minLevel
    ) implements StageGateDeclaration {
        public EnchantGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            enchants = StageGateKind.immutableSet(enchants, "enchants", UnaryOperator.identity());
            if (minLevel < 1) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Stage gate '" + id + "' minLevel must be >= 1, got: " + minLevel);
            }
            StageGateKind.requireTarget(id, !enchants.isEmpty());
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.ENCHANT;
        }
    }

    /**
     * Loot drop filtering/replacement stage gate declaration.
     */
    record LootGate(
            NekoId id,
            String stage,
            int priority,
            StageScope scope,
            String lockedMessage,
            Set<NekoId> items,
            Set<NekoId> tags,
            Set<NekoId> fromLootTables,
            Set<NekoId> fromEntities,
            @Nullable NekoId replacementItem
    ) implements StageGateDeclaration {
        public LootGate {
            StageGateKind.requireRuleId(id);
            stage = StageGateKind.requireStage(stage);
            scope = StageGateKind.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            items = StageGateKind.immutableSet(items, "items", UnaryOperator.identity());
            tags = StageGateKind.immutableSet(tags, "tags", StageGateKind::normalizeTagId);
            fromLootTables = StageGateKind.immutableSet(fromLootTables, "fromLootTables", UnaryOperator.identity());
            fromEntities = StageGateKind.immutableSet(fromEntities, "fromEntities", UnaryOperator.identity());
            StageGateKind.requireTarget(
                    id,
                    !items.isEmpty()
                            || !tags.isEmpty()
                            || !fromLootTables.isEmpty()
                            || !fromEntities.isEmpty()
            );
        }

        @Override
        public StageGateKind kind() {
            return StageGateKind.LOOT;
        }
    }
}
