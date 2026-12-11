package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageScope;
import org.jetbrains.annotations.Nullable;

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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            items = StageGateSupport.immutableSet(items, "items", UnaryOperator.identity());
            tags = StageGateSupport.immutableSet(tags, "tags", StageGateSupport::normalizeTagId);
            namespaces = StageGateSupport.immutableSet(namespaces, "namespaces", StageGateSupport::validateNamespace);
            lockedName = Objects.requireNonNullElse(lockedName, "");
            StageGateSupport.requireTarget(id, !items.isEmpty() || !tags.isEmpty() || !namespaces.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            blocks = StageGateSupport.immutableSet(blocks, "blocks", UnaryOperator.identity());
            tags = StageGateSupport.immutableSet(tags, "tags", StageGateSupport::normalizeTagId);
            namespaces = StageGateSupport.immutableSet(namespaces, "namespaces", StageGateSupport::validateNamespace);
            if (minAge != null && minAge < 0) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Stage gate '" + id + "' minAge cannot be negative: " + minAge);
            }
            StageGateSupport.requireTarget(id, !blocks.isEmpty() || !tags.isEmpty() || !namespaces.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            recipeIds = StageGateSupport.immutableSet(recipeIds, "recipeIds", UnaryOperator.identity());
            outputItems = StageGateSupport.immutableSet(outputItems, "outputItems", UnaryOperator.identity());
            outputTags = StageGateSupport.immutableSet(outputTags, "outputTags", StageGateSupport::normalizeTagId);
            recipeTypes = StageGateSupport.immutableSet(recipeTypes, "recipeTypes", UnaryOperator.identity());
            namespaces = StageGateSupport.immutableSet(namespaces, "namespaces", StageGateSupport::validateNamespace);
            StageGateSupport.requireTarget(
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            menus = StageGateSupport.immutableSet(menus, "menus", UnaryOperator.identity());
            StageGateSupport.requireTarget(id, !menus.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            dimensions = StageGateSupport.immutableSet(dimensions, "dimensions", UnaryOperator.identity());
            StageGateSupport.requireTarget(id, !dimensions.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            shapes = StageGateSupport.immutableList(shapes, "shapes", "shape");
            StageGateSupport.requireTarget(id, !shapes.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            entityTypes = StageGateSupport.immutableSet(entityTypes, "entityTypes", UnaryOperator.identity());
            tags = StageGateSupport.immutableSet(tags, "tags", StageGateSupport::normalizeTagId);
            namespaces = StageGateSupport.immutableSet(namespaces, "namespaces", StageGateSupport::validateNamespace);
            StageGateSupport.requireTarget(id, !entityTypes.isEmpty() || !tags.isEmpty() || !namespaces.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            effects = StageGateSupport.immutableSet(effects, "effects", UnaryOperator.identity());
            StageGateSupport.requireTarget(id, !effects.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            enchants = StageGateSupport.immutableSet(enchants, "enchants", UnaryOperator.identity());
            if (minLevel < 1) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Stage gate '" + id + "' minLevel must be >= 1, got: " + minLevel);
            }
            StageGateSupport.requireTarget(id, !enchants.isEmpty());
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
            StageGateSupport.requireRuleId(id);
            stage = StageGateSupport.requireStage(stage);
            scope = StageGateSupport.requireScope(scope);
            lockedMessage = Objects.requireNonNullElse(lockedMessage, "");
            items = StageGateSupport.immutableSet(items, "items", UnaryOperator.identity());
            tags = StageGateSupport.immutableSet(tags, "tags", StageGateSupport::normalizeTagId);
            fromLootTables = StageGateSupport.immutableSet(fromLootTables, "fromLootTables", UnaryOperator.identity());
            fromEntities = StageGateSupport.immutableSet(fromEntities, "fromEntities", UnaryOperator.identity());
            StageGateSupport.requireTarget(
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
