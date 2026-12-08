// 1.21.1 implementation, paired with the 26.x file of the same name under the version tree's src/.
// Publishes item components through the reflective Item.components field and models fireResistant
// as the FIRE_RESISTANT:Unit component, so no damage type registry is needed.
package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.BlockEvents;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.modification.ModificationApplier;
import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.modification.ModificationDeclaration;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Locale;

/// Collects, validates, and applies item and block property modifications on the server; the
/// 1.21.1 twin of the 26.x file, carrying the same shared semantics. This node differs in:
///
/// - item components are published by writing the `Item#components` field reflectively
///   (26.x calls `Holder.Reference#bindComponents`);
/// - `fireResistant` is the `FIRE_RESISTANT:Unit` component (26.x uses `DAMAGE_RESISTANT`
///   plus an `IS_FIRE` `HolderSet`, which needs the server's damage type registry), so
///   candidate collection does not wait for server binding;
/// - [bindServer(MinecraftServer)] tracks the active server for client modification sync.
public final class ModificationDomainOwner implements CandidateDomainCollector, ModificationApplier, AutoCloseable {

    /// Collector identifier (aligned with `ModificationCandidatePlan.DOMAIN`).
    public static final String DOMAIN = ModificationCandidatePlan.DOMAIN;

    /// Stack size limit aligned with 26.x; 1.21.1 has no `ABSOLUTE_MAX_STACK_SIZE` constant.
    private static final int MAX_STACK_SIZE_LIMIT = 99;

    /// Original item default components captured before first modification, held per runtime root.
    private final Map<String, DataComponentMap> itemBaselines = new LinkedHashMap<>();
    /// Original block property snapshots, including the original light-emission functions.
    private final Map<String, BlockModificationJS.PropertySnapshot> blockBaselines = new LinkedHashMap<>();
    /// Server bound at about-to-start, used to sync committed plans to connected clients.
    private volatile MinecraftServer boundServer;
    /// Most recent collection/application outcome exposed for diagnostics.
    private volatile Diagnostics lastDiagnostics = new Diagnostics(Outcome.INITIAL, "none", 0, 0, List.of(), null);
    /// Fingerprint of the last successfully applied plan, used to skip duplicate startup runs.
    private volatile String lastAppliedFingerprint;

    /// Snapshot of the last successfully published declarations, used for client catch-up on login.
    private volatile List<ModificationDeclaration> activeDeclarations = List.of();
    private volatile long syncGeneration;

    public ModificationDomainOwner() {
    }

    // ---- Server binding and client sync ----

    /// Binds the server at about-to-start for client modification sync.
    public void bindServer(MinecraftServer server) {
        this.boundServer = server;
    }

    /// Unbinds when the server stops.
    public void clearServer() {
        this.boundServer = null;
    }

    /// Sends the current committed plan to a newly logged-in player.
    public void syncTo(ServerPlayer player) {
        if (player != null && boundServer != null) {
            ModificationSyncWire.sendTo(player, syncGeneration, activeDeclarations);
        }
    }

    /// Sends the committed plan to all connected clients after a successful server apply.
    private void syncToClients(List<ModificationDeclaration> declarations) {
        if (boundServer != null) {
            ModificationSyncWire.broadcast(syncGeneration, declarations);
        }
    }

    // ---- CandidateDomainCollector (DOMAIN_PLAN stage) ----

    @Override
    public String domain() {
        return DOMAIN;
    }

    @Override
    public ScriptType scriptType() {
        return ScriptType.SERVER;
    }

    @Override
    public void collect(CandidateDomainCollector.Handle handle) {
        ModificationCandidatePlan plan = new ModificationCandidatePlan(this);
        handle.dispatch(ItemEvents.MODIFICATION, new ItemModificationEventJS(plan));
        handle.dispatch(BlockEvents.MODIFICATION, new BlockModificationEventJS(plan));
        handle.registerPlan(plan);
    }

    // ---- Initial generation (collection point at server startup) ----

    /// Collects, preflights, and applies modifications for the initial generation by dispatching
    /// to active listeners. If preflight fails, the entire batch is blocked without partial changes
    /// and the error is recorded in diagnostics. Skips re-applying if the plan fingerprint matches
    /// the last successfully applied plan.
    public void applyInitialPlan(MinecraftServer server) {
        bindServer(server);
        ModificationCandidatePlan plan = new ModificationCandidatePlan(this);
        try {
            ItemEvents.MODIFICATION.postForCollection(new ItemModificationEventJS(plan));
            BlockEvents.MODIFICATION.postForCollection(new BlockModificationEventJS(plan));
        } catch (Throwable t) {
            lastDiagnostics = new Diagnostics(Outcome.RECOVERY_FAILED, "startup-dispatch",
                    0, 0, List.of(), String.valueOf(t));
            NekoJS.LOGGER.error("NekoJS modification startup dispatch failed; keeping existing values", t);
            return;
        }
        String fingerprint = ModificationCandidatePlan.fingerprintOf(
                adapterId(), plan.declarations(), plan.collectionFailure());
        if (fingerprint.equals(lastAppliedFingerprint)) {
            lastDiagnostics = new Diagnostics(Outcome.SKIPPED_IDENTICAL, "startup",
                    countKind(plan.declarations(), "item"), countKind(plan.declarations(), "block"), List.of(), null);
            return;
        }
        try {
            plan.preflight();
        } catch (Throwable t) {
            lastDiagnostics = new Diagnostics(Outcome.BLOCKED, "startup",
                    countKind(plan.declarations(), "item"), countKind(plan.declarations(), "block"), List.of(), String.valueOf(t));
            NekoJS.LOGGER.error("NekoJS modification plan blocked at startup (keeping existing values): {}", t.toString());
            return;
        }
        apply(plan.declarations(), "startup");
    }

    // ---- ModificationApplier: preflight and apply ----

    @Override
    public String adapterId() {
        return "1.21.1-node";
    }

    @Override
    public void preflight(List<ModificationDeclaration> declarations) {
        for (ModificationDeclaration declaration : declarations) {
            switch (declaration.kind()) {
                case "item" -> preflightItem(declaration);
                case "block" -> preflightBlock(declaration);
                default -> throw new IllegalArgumentException(
                        "Unknown modification kind '" + declaration.kind() + "': expected item or block");
            }
        }
    }

    private void preflightItem(ModificationDeclaration declaration) {
        ResourceLocation id = ResourceLocation.tryParse(declaration.targetId());
        Item item = id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null) {
            throw new IllegalArgumentException("Unknown item: " + declaration.targetId());
        }
        DataComponentMap base = baselineItemComponents(declaration.targetId(), item);
        Map<String, Object> properties = declaration.properties();
        Integer stack = intProperty(properties, "maxStackSize");
        Integer damage = intProperty(properties, "maxDamage");
        if (stack != null && (stack < 1 || stack > MAX_STACK_SIZE_LIMIT)) {
            throw new IllegalArgumentException("Invalid maxStackSize " + stack
                    + ": must be between 1 and " + MAX_STACK_SIZE_LIMIT);
        }
        if (damage != null && damage < 0) {
            throw new IllegalArgumentException("Invalid maxDamage " + damage + ": must be >= 0");
        }
        int effectiveStack = stack != null ? stack
                : base.getOrDefault(DataComponents.MAX_STACK_SIZE, 1);
        int effectiveDamage = damage != null ? damage
                : base.getOrDefault(DataComponents.MAX_DAMAGE, 0);
        if (effectiveStack > 1 && effectiveDamage > 0) {
            throw new IllegalArgumentException("Cannot combine maxStackSize=" + effectiveStack
                    + " with maxDamage=" + effectiveDamage
                    + ": stackable items cannot be damageable (set maxStackSize = 1)");
        }
    }

    private void preflightBlock(ModificationDeclaration declaration) {
        ResourceLocation id = ResourceLocation.tryParse(declaration.targetId());
        Block block = id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        if (block == null) {
            throw new IllegalArgumentException("Unknown block: " + declaration.targetId());
        }
        Map<String, Object> properties = declaration.properties();
        Float hardness = floatProperty(properties, "hardness");
        Float resistance = floatProperty(properties, "resistance");
        Integer lightLevel = intProperty(properties, "lightLevel");
        Float friction = floatProperty(properties, "friction");
        BlockModificationJS.validateRanges(hardness, resistance, lightLevel, friction);
    }

    /// Restores all baselines held by NekoJS and then applies the new plan in declaration order
    /// (each declaration builds on the baseline, so a later declaration for the same target
    /// replaces earlier ones). If an unexpected error occurs after preflight, attempts to restore
    /// baselines, records [Outcome#RECOVERY_FAILED], and rethrows.
    @Override
    public void apply(List<ModificationDeclaration> declarations) {
        apply(declarations, "commit");
    }

    private void apply(List<ModificationDeclaration> declarations, String source) {
        List<String> restored = new ArrayList<>();
        try {
            // (1) Restore NekoJS baselines so targets omitted from the new plan return to original values
            for (Map.Entry<String, DataComponentMap> entry : itemBaselines.entrySet()) {
                Item item = resolveItem(entry.getKey());
                if (item != null) {
                    ItemModificationEventJS.applyComponents(item, entry.getValue());
                    restored.add("item:" + entry.getKey());
                }
            }
            for (Map.Entry<String, BlockModificationJS.PropertySnapshot> entry : blockBaselines.entrySet()) {
                Block block = resolveBlock(entry.getKey());
                if (block != null) {
                    entry.getValue().applyTo(block);
                    restored.add("block:" + entry.getKey());
                }
            }
            // (2) Apply declarations in order, each starting from baseline
            for (ModificationDeclaration declaration : declarations) {
                switch (declaration.kind()) {
                    case "item" -> applyItem(declaration);
                    case "block" -> applyBlock(declaration);
                    default -> throw new IllegalArgumentException(
                            "Unknown modification kind '" + declaration.kind() + "'");
                }
            }
            lastAppliedFingerprint = ModificationCandidatePlan.fingerprintOf(adapterId(), declarations, null);
            boolean restoredOnly = declarations.isEmpty();
            lastDiagnostics = new Diagnostics(restoredOnly ? Outcome.RESTORED : Outcome.APPLIED, source,
                    countKind(declarations, "item"), countKind(declarations, "block"), List.copyOf(restored), null);
            activeDeclarations = List.copyOf(declarations);
            syncGeneration++;
            syncToClients(activeDeclarations);
            if (!declarations.isEmpty()) {
                NekoJS.LOGGER.info("NekoJS modifications applied at {} ({} item(s), {} block(s))",
                        source, countKind(declarations, "item"), countKind(declarations, "block"));
            }
        } catch (Throwable t) {
            // Best-effort baseline restore before reporting the failure
            try {
                for (Map.Entry<String, DataComponentMap> entry : itemBaselines.entrySet()) {
                    Item item = resolveItem(entry.getKey());
                    if (item != null) ItemModificationEventJS.applyComponents(item, entry.getValue());
                }
                for (Map.Entry<String, BlockModificationJS.PropertySnapshot> entry : blockBaselines.entrySet()) {
                    Block block = resolveBlock(entry.getKey());
                    if (block != null) entry.getValue().applyTo(block);
                }
            } catch (Throwable suppressed) {
                t.addSuppressed(suppressed);
            }
            // Clear the last applied fingerprint so a subsequent run will not treat a failed batch
            // as SKIPPED_IDENTICAL while targets actually sit at baseline.
            lastAppliedFingerprint = null;
            lastDiagnostics = new Diagnostics(Outcome.RECOVERY_FAILED, source,
                    countKind(declarations, "item"), countKind(declarations, "block"),
                    List.copyOf(restored), String.valueOf(t));
            throw t instanceof RuntimeException runtime ? runtime
                    : new IllegalStateException("modification apply failed", t);
        }
    }

    private void applyItem(ModificationDeclaration declaration) {
        Item item = resolveItem(declaration.targetId());
        if (item == null) {
            throw new IllegalStateException("Item disappeared between preflight and apply: "
                    + declaration.targetId());
        }
        DataComponentMap base = baselineItemComponents(declaration.targetId(), item);
        DataComponentMap.Builder builder = DataComponentMap.builder().addAll(base);
        applyItemProperties(builder, declaration.properties());
        ItemModificationEventJS.applyComponents(item, builder.build());
    }

    private void applyItemProperties(DataComponentMap.Builder builder, Map<String, Object> properties) {
        if (properties.containsKey("maxStackSize")) {
            builder.set(DataComponents.MAX_STACK_SIZE, (Integer) properties.get("maxStackSize"));
        }
        if (properties.containsKey("maxDamage")) {
            builder.set(DataComponents.MAX_DAMAGE, (Integer) properties.get("maxDamage"));
        }
        if (properties.containsKey("rarity")) {
            builder.set(DataComponents.RARITY,
                    Rarity.valueOf(String.valueOf(properties.get("rarity")).toUpperCase(Locale.ROOT)));
        }
        if (properties.containsKey("fireResistant")) {
            boolean fireResistant = Boolean.TRUE.equals(properties.get("fireResistant"));
            builder.set(DataComponents.FIRE_RESISTANT, fireResistant ? Unit.INSTANCE : null);
        }
    }

    private void applyBlock(ModificationDeclaration declaration) {
        Block block = resolveBlock(declaration.targetId());
        if (block == null) {
            throw new IllegalStateException("Block disappeared between preflight and apply: "
                    + declaration.targetId());
        }
        BlockModificationJS.PropertySnapshot baseline = blockBaselines.computeIfAbsent(
                declaration.targetId(), key -> BlockModificationJS.PropertySnapshot.capture(block));
        baseline.applyTo(block);
        BlockModificationJS view = new BlockModificationJS(block);
        Map<String, Object> properties = declaration.properties();
        Float hardness = floatProperty(properties, "hardness");
        if (hardness != null) view.setHardness(hardness);
        Float resistance = floatProperty(properties, "resistance");
        if (resistance != null) view.setResistance(resistance);
        Integer lightLevel = intProperty(properties, "lightLevel");
        if (lightLevel != null) view.setLightLevel(lightLevel);
        if (properties.containsKey("requiresTool")) view.setRequiresTool((Boolean) properties.get("requiresTool"));
        Float friction = floatProperty(properties, "friction");
        if (friction != null) view.setFriction(friction);
        Float jumpFactor = floatProperty(properties, "jumpFactor");
        if (jumpFactor != null) view.setJumpFactor(jumpFactor);
        view.applyTo(block);
    }

    private DataComponentMap baselineItemComponents(String targetId, Item item) {
        return itemBaselines.computeIfAbsent(targetId, key -> item.components());
    }

    private static Item resolveItem(String targetId) {
        ResourceLocation id = ResourceLocation.tryParse(targetId);
        return id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
    }

    private static Block resolveBlock(String targetId) {
        ResourceLocation id = ResourceLocation.tryParse(targetId);
        return id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
    }

    private static Integer intProperty(Map<String, Object> properties, String name) {
        Object value = properties.get(name);
        return value == null ? null : ((Number) value).intValue();
    }

    private static Float floatProperty(Map<String, Object> properties, String name) {
        Object value = properties.get(name);
        return value == null ? null : ((Number) value).floatValue();
    }

    private static int countKind(List<ModificationDeclaration> declarations, String kind) {
        return (int) declarations.stream().filter(d -> d.kind().equals(kind)).count();
    }

    // ---- Diagnostics (public view) ----

    /// Returns diagnostics for the most recent collection or apply run.
    public Diagnostics lastDiagnostics() {
        return lastDiagnostics;
    }

    /// Restores all captured baselines and clears state when the runtime root closes.
    @Override
    public void close() {
        try {
            for (Map.Entry<String, DataComponentMap> entry : itemBaselines.entrySet()) {
                Item item = resolveItem(entry.getKey());
                if (item != null) ItemModificationEventJS.applyComponents(item, entry.getValue());
            }
            for (Map.Entry<String, BlockModificationJS.PropertySnapshot> entry : blockBaselines.entrySet()) {
                Block block = resolveBlock(entry.getKey());
                if (block != null) entry.getValue().applyTo(block);
            }
        } finally {
            itemBaselines.clear();
            blockBaselines.clear();
            lastAppliedFingerprint = null;
            boundServer = null;
            activeDeclarations = List.of();
        }
    }

    /// Outcome of the most recent modification collection or apply run.
    public enum Outcome {
        INITIAL, APPLIED, RESTORED, SKIPPED_IDENTICAL, BLOCKED, RECOVERY_FAILED
    }

    /// Diagnostic snapshot of the most recent modification run.
    public record Diagnostics(Outcome outcome, String source, int itemDeclarations, int blockDeclarations,
                              List<String> restoredTargets, String detail) {
    }
}
