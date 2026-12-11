package com.tkisor.nekojs.core.stage.gate;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageDefinition;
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
import com.tkisor.nekojs.core.stage.StageStore;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/// Candidate generation plan for `StageEvents.customize` definitions and `StageEvents.gates`
/// declarative stage gate rules.
///
/// Participates in joint `CandidateStatePlan` preflight and publication:
/// - `preflight()` validates unique stage definition names, unique gate rule IDs, non-blank stage
///   identifiers, and explicit registry targets against `StageRegistryAccess` without mutating
///   active server state.
/// - `publish()` atomically installs customized `StageDefinition`s into `StageStore` and swaps the
///   active `CompiledStageGateSnapshot` via the commit callback.
public final class StageCandidatePlan implements CandidateStatePlan {

    /// Plan domain identifier reported in structured reload failure diagnostics.
    public static final String DOMAIN = "stage-gates";

    private final List<StageDefinition> definitions = new ArrayList<>();
    private final List<StageGateDeclaration> declarations = new ArrayList<>();
    private final Set<NekoId> whitelistedContainers = new LinkedHashSet<>();
    private final Map<NekoId, Set<Integer>> whitelistedContainerSlots = new LinkedHashMap<>();

    private final @Nullable StageStore stageStore;
    private final InlineRecipeStageRegistry inlineRecipes;
    private final StageRegistryAccess registries;
    private final @Nullable BiConsumer<List<StageDefinition>, CompiledStageGateSnapshot> commitCallback;

    private volatile @Nullable String collectionFailure;
    private volatile @Nullable Throwable collectionError;
    private volatile @Nullable CompiledStageGateSnapshot preflightSnapshot;
    private volatile boolean published;
    private volatile boolean discarded;

    /// Creates a candidate stage plan wired to a `StageStore`, `InlineRecipeStageRegistry`,
    /// `StageRegistryAccess`, and active snapshot commit callback.
    public StageCandidatePlan(
            @Nullable Collection<StageDefinition> definitions,
            @Nullable Collection<StageGateDeclaration> declarations,
            @Nullable Collection<NekoId> whitelistedContainers,
            @Nullable StageStore stageStore,
            @Nullable InlineRecipeStageRegistry inlineRecipes,
            StageRegistryAccess registries,
            @Nullable Consumer<CompiledStageGateSnapshot> snapshotConsumer
    ) {
        this(
                definitions,
                declarations,
                whitelistedContainers,
                stageStore,
                inlineRecipes,
                registries,
                snapshotConsumer == null ? null : (defs, snapshot) -> snapshotConsumer.accept(snapshot)
        );
    }

    /// Creates a candidate stage plan using `InlineRecipeStageRegistry.SHARED`.
    public StageCandidatePlan(
            @Nullable Collection<StageDefinition> definitions,
            @Nullable Collection<StageGateDeclaration> declarations,
            @Nullable Collection<NekoId> whitelistedContainers,
            @Nullable StageStore stageStore,
            StageRegistryAccess registries,
            @Nullable Consumer<CompiledStageGateSnapshot> snapshotConsumer
    ) {
        this(
                definitions,
                declarations,
                whitelistedContainers,
                stageStore,
                InlineRecipeStageRegistry.SHARED,
                registries,
                snapshotConsumer
        );
    }

    /// Creates a candidate stage plan with a combined definitions + compiled snapshot commit callback.
    public StageCandidatePlan(
            @Nullable Collection<StageDefinition> definitions,
            @Nullable Collection<StageGateDeclaration> declarations,
            @Nullable Collection<NekoId> whitelistedContainers,
            @Nullable StageStore stageStore,
            @Nullable InlineRecipeStageRegistry inlineRecipes,
            StageRegistryAccess registries,
            @Nullable BiConsumer<List<StageDefinition>, CompiledStageGateSnapshot> commitCallback
    ) {
        this.registries = Objects.requireNonNull(registries, "registries");
        if (definitions != null) {
            this.definitions.addAll(definitions);
        }
        if (declarations != null) {
            this.declarations.addAll(declarations);
        }
        if (whitelistedContainers != null) {
            this.whitelistedContainers.addAll(whitelistedContainers);
        }
        this.stageStore = stageStore;
        this.inlineRecipes = inlineRecipes != null ? inlineRecipes : InlineRecipeStageRegistry.SHARED;
        this.commitCallback = commitCallback;
    }

    /// Creates an initially empty candidate stage plan for incremental collection before preflight.
    public StageCandidatePlan(
            @Nullable StageStore stageStore,
            @Nullable InlineRecipeStageRegistry inlineRecipes,
            StageRegistryAccess registries,
            @Nullable Consumer<CompiledStageGateSnapshot> snapshotConsumer
    ) {
        this(null, null, null, stageStore, inlineRecipes, registries, snapshotConsumer);
    }

    @Override
    public String domain() {
        return DOMAIN;
    }

    /// Appends candidate stage definitions during collection.
    public synchronized void addDefinitions(Collection<StageDefinition> items) {
        ensureMutable();
        requireNoNullElements(items, "definition");
        this.definitions.addAll(items);
        this.preflightSnapshot = null;
    }

    /// Appends a single candidate stage definition during collection.
    public synchronized void addDefinition(StageDefinition definition) {
        ensureMutable();
        this.definitions.add(Objects.requireNonNull(definition, "definition"));
        this.preflightSnapshot = null;
    }

    /// Appends candidate stage gate declarations during collection.
    public synchronized void addDeclarations(Collection<StageGateDeclaration> items) {
        ensureMutable();
        requireNoNullElements(items, "declaration");
        this.declarations.addAll(items);
        this.preflightSnapshot = null;
    }

    /// Appends a single candidate stage gate declaration during collection.
    public synchronized void addDeclaration(StageGateDeclaration declaration) {
        ensureMutable();
        this.declarations.add(Objects.requireNonNull(declaration, "declaration"));
        this.preflightSnapshot = null;
    }

    /// Appends whitelisted container menu IDs during collection.
    public synchronized void addWhitelistedContainers(Collection<NekoId> menuIds) {
        ensureMutable();
        requireNoNullElements(menuIds, "menuId");
        this.whitelistedContainers.addAll(menuIds);
        this.preflightSnapshot = null;
    }

    /// Appends whitelisted slot indices per container menu ID during collection.
    public synchronized void addWhitelistedContainerSlots(Map<NekoId, Set<Integer>> menuSlots) {
        ensureMutable();
        Objects.requireNonNull(menuSlots, "menuSlots");
        this.preflightSnapshot = null;
        for (var entry : menuSlots.entrySet()) {
            NekoId menuId = entry.getKey();
            Set<Integer> slots = entry.getValue();
            if (slots == null || slots.isEmpty()) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Whitelisted container requires at least one slot ID: " + menuId);
            }
            whitelistedContainerSlots.computeIfAbsent(menuId, key -> new LinkedHashSet<>()).addAll(slots);
        }
    }

    private void ensureMutable() {
        if (published || discarded) {
            throw new IllegalStateException("[NEKO-4071] Cannot mutate a finalized stage candidate plan");
        }
        if (collectionFailure != null) {
            throw new IllegalStateException(
                    "[NEKO-4071] Cannot mutate a failed stage candidate plan: " + collectionFailure,
                    collectionError
            );
        }
    }

    /// Records a collection failure so `preflight()` rejects the entire candidate batch.
    public synchronized void fail(String reason, @Nullable Throwable error) {
        if (collectionFailure == null) {
            collectionFailure = reason != null ? reason : "stage candidate collection failed";
            collectionError = error;
        }
    }

    /// Returns an immutable snapshot of candidate stage definitions.
    public synchronized List<StageDefinition> definitions() {
        return List.copyOf(definitions);
    }

    /// Returns an immutable snapshot of candidate stage gate declarations.
    public synchronized List<StageGateDeclaration> declarations() {
        return List.copyOf(declarations);
    }

    /// Returns an immutable snapshot of candidate whitelisted container menu IDs.
    public synchronized Set<NekoId> whitelistedContainers() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(whitelistedContainers));
    }

    /// Returns `true` if this plan has already published at commit time.
    public boolean isPublished() {
        return published;
    }

    @Override
    public synchronized void preflight() {
        if (collectionFailure != null) {
            if (collectionError instanceof IllegalArgumentException iae) {
                throw iae;
            }
            throw new IllegalStateException(
                    "[NEKO-4071] Stage candidate collection failed: " + collectionFailure,
                    collectionError
            );
        }

        validateDefinitions(this.definitions);
        validateWhitelistedContainers(this.whitelistedContainers, this.registries);
        validateWhitelistedContainerSlots(this.whitelistedContainerSlots, this.registries);
        validateDeclarations(this.declarations, this.registries);

        var inline = this.inlineRecipes.snapshot();
        if (this.registries.recipeTableBound()) {
            for (NekoId recipeId : inline.keySet()) {
                if (!this.registries.recipeExists(recipeId)) {
                    throw new IllegalArgumentException(
                            "[NEKO-4071] Inline stage targets an unknown recipe: " + recipeId);
                }
            }
        }
        this.preflightSnapshot = CompiledStageGateSnapshot.compile(
                this.declarations,
                this.whitelistedContainers,
                this.whitelistedContainerSlots,
                inline,
                this.registries
        );
    }

    @Override
    public synchronized void publish() {
        if (discarded) {
            throw new IllegalStateException("[NEKO-4071] Cannot publish a discarded stage candidate plan");
        }
        if (published) {
            return;
        }
        List<StageDefinition> frozenDefinitions = List.copyOf(this.definitions);
        CompiledStageGateSnapshot compiled = this.preflightSnapshot;
        if (compiled == null) {
            preflight();
            compiled = Objects.requireNonNull(this.preflightSnapshot);
        } else {
            // Ensure any inline recipe gates registered since preflight are merged atomically.
            var latest = this.inlineRecipes.snapshot();
            if (!compiled.hasInlineRecipeEntries(latest)) {
                preflight();
                compiled = Objects.requireNonNull(this.preflightSnapshot);
            }
        }

        if (this.stageStore != null) {
            this.stageStore.setDefinitions(frozenDefinitions);
        }
        if (this.commitCallback != null) {
            this.commitCallback.accept(frozenDefinitions, compiled);
        }
        this.preflightSnapshot = compiled;
        this.published = true;
    }

    /// Convenience alias executing `publish()` and returning the committed snapshot.
    public synchronized CompiledStageGateSnapshot apply() {
        publish();
        return Objects.requireNonNull(this.preflightSnapshot);
    }

    @Override
    public synchronized void discard() {
        if (published || discarded) {
            return;
        }
        this.discarded = true;
        this.preflightSnapshot = null;
    }

    // ---- Static preflight validation helpers ----

    private static <T> void requireNoNullElements(Collection<T> items, String elementName) {
        Objects.requireNonNull(items, "items");
        for (T item : items) {
            Objects.requireNonNull(item, elementName);
        }
    }

    private static void validateDefinitions(List<StageDefinition> definitions) {
        Set<String> seenStages = new LinkedHashSet<>(definitions.size());
        for (StageDefinition def : definitions) {
            if (def == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage definition entry cannot be null");
            }
            String stage = def.stage();
            validateStageLength(stage, "stage customization");
            if (!seenStages.add(stage)) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Duplicate stage customization for stage: " + stage
                );
            }
        }
    }

    private static void validateWhitelistedContainers(
            Set<NekoId> whitelistedContainers,
            StageRegistryAccess registries
    ) {
        for (NekoId menuId : whitelistedContainers) {
            if (menuId == null) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Whitelisted container menu ID cannot be null"
                );
            }
            if (!registries.menuExists(menuId)) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Unknown menu '" + menuId + "' in stage gate whitelistedContainers"
                );
            }
        }
    }

    private static void validateWhitelistedContainerSlots(
            Map<NekoId, Set<Integer>> menuSlots,
            StageRegistryAccess registries
    ) {
        validateWhitelistedContainers(menuSlots.keySet(), registries);
        for (var entry : menuSlots.entrySet()) {
            for (Integer slotId : entry.getValue()) {
                if (slotId == null || slotId < 0) {
                    throw new IllegalArgumentException(
                            "[NEKO-4071] Invalid whitelisted container slot ID " + slotId + " for " + entry.getKey()
                    );
                }
            }
        }
    }

    private static void validateDeclarations(
            List<StageGateDeclaration> declarations,
            StageRegistryAccess registries
    ) {
        Set<NekoId> seenRuleIds = new LinkedHashSet<>(declarations.size());
        boolean worldRegistriesBound = registries.worldRegistriesBound();
        boolean recipeTableBound = registries.recipeTableBound();
        for (StageGateDeclaration decl : declarations) {
            if (decl == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate declaration cannot be null");
            }
            NekoId ruleId = decl.id();
            if (!seenRuleIds.add(ruleId)) {
                throw new IllegalArgumentException("[NEKO-4071] Duplicate stage gate id: " + ruleId);
            }
            validateStageLength(decl.stage(), "stage gate '" + ruleId + "'");

            switch (decl) {
                case ItemGate itemGate ->
                        requireAllExist(itemGate.items(), registries::itemExists, "item", ruleId);
                case BlockGate blockGate ->
                        requireAllExist(blockGate.blocks(), registries::blockExists, "block", ruleId);
                case RecipeGate recipeGate -> {
                    if (recipeTableBound) {
                        requireAllExist(recipeGate.recipeIds(), registries::recipeExists, "recipe", ruleId);
                    }
                    requireAllExist(recipeGate.recipeTypes(), registries::recipeTypeExists, "recipe type", ruleId);
                    requireAllExist(recipeGate.outputItems(), registries::itemExists, "item", ruleId);
                }
                case ContainerGate containerGate ->
                        requireAllExist(containerGate.menus(), registries::menuExists, "menu", ruleId);
                case DimensionGate dimensionGate -> {
                    if (worldRegistriesBound) {
                        requireAllExist(dimensionGate.dimensions(), registries::dimensionExists, "dimension", ruleId);
                    }
                }
                case RegionGate regionGate -> {
                    if (worldRegistriesBound) {
                        for (RegionShape shape : regionGate.shapes()) {
                            NekoId dimensionId = shape.dimension();
                            requireExists(registries.dimensionExists(dimensionId), "dimension", dimensionId, ruleId);
                        }
                    }
                }
                case EntityGate entityGate ->
                        requireAllExist(entityGate.entityTypes(), registries::entityTypeExists, "entity", ruleId);
                case EffectGate effectGate ->
                        requireAllExist(effectGate.effects(), registries::effectExists, "effect", ruleId);
                case EnchantGate enchantGate -> {
                    if (worldRegistriesBound) {
                        requireAllExist(enchantGate.enchants(), registries::enchantmentExists, "enchantment", ruleId);
                    }
                }
                case LootGate lootGate -> {
                    requireAllExist(lootGate.items(), registries::itemExists, "item", ruleId);
                    if (lootGate.replacementItem() != null) {
                        requireExists(
                                registries.itemExists(lootGate.replacementItem()),
                                "item",
                                lootGate.replacementItem(),
                                ruleId
                        );
                    }
                    requireAllExist(lootGate.fromEntities(), registries::entityTypeExists, "entity", ruleId);
                }
            }
        }
    }

    private static void validateStageLength(String stage, String context) {
        if (stage.length() > StageStore.MAX_STAGE_NAME_LENGTH) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Stage name exceeds " + StageStore.MAX_STAGE_NAME_LENGTH + " chars in " + context
            );
        }
    }

    private static void requireAllExist(
            Collection<NekoId> targets,
            Predicate<NekoId> existsCheck,
            String kind,
            NekoId ruleId
    ) {
        for (NekoId targetId : targets) {
            requireExists(existsCheck.test(targetId), kind, targetId, ruleId);
        }
    }

    private static void requireExists(boolean exists, String kind, NekoId targetId, NekoId ruleId) {
        if (!exists) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Unknown " + kind + " '" + targetId + "' in stage gate '" + ruleId + "'"
            );
        }
    }
}
