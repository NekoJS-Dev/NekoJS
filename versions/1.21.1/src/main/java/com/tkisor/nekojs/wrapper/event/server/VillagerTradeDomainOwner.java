// 1.21.1 implementation, paired with the 26.x file of the same name under the version tree's src/.
// The 26.x file carries //? if >=26 guards. This node's registry shape is the classic static pools
// (VillagerTrades.TRADES / WANDERING_TRADER_TRADES), unlike the reloadable VILLAGER_TRADE /
// TRADE_SET registries on 26.x, so this node's paired file is implemented separately.
package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.ServerEvents;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.villager.VillagerTradeApplier;
import com.tkisor.nekojs.core.villager.VillagerTradeCandidatePlan;
import com.tkisor.nekojs.core.villager.VillagerTradeDeclaration;
import com.tkisor.nekojs.core.villager.VillagerTradeDeclarationEventJS;
import com.tkisor.nekojs.core.villager.VillagerTradeDomainState;
import com.tkisor.nekojs.core.villager.VillagerTradeReloadEventJS;
import com.tkisor.nekojs.core.villager.VillagerTradeSetSnapshot;
import com.tkisor.nekojs.core.villager.VillagerTradeUnavailableException;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerTrades;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import com.tkisor.nekojs.core.villager.VillagerTradesFacade;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import sun.misc.Unsafe;

/**
 * Domain owner and 1.21.1 adapter for villager trades: the 1.21.1 twin of the 26.x owner.
 *
 * <p>Registry shape differs: 1.21.1 keeps trades in the two static pools
 * {@code VillagerTrades.TRADES} (profession -> level -> listings) and
 * {@code VillagerTrades.WANDERING_TRADER_TRADES} (level -> listings), so the trade set id is the
 * pool id ({@code '<profession>/level_<n>'} or {@code 'wandering_trader/<pool>'}). The pools are
 * plain static fields, so they are replaced with rebuilt immutable copies instead of reflective
 * registry surgery.
 *
 * <p>Everything else behaves like 26.x: collection is inert
 * ({@link CandidateDomainCollector}), the preflight decides when to commit, and the commit
 * restores the captured vanilla pools before applying the complete new plan. So a declaration
 * that disappeared never keeps stale listings, and an ordinary reload never deletes vanilla
 * trades.
 */
public final class VillagerTradeDomainOwner
        implements CandidateDomainCollector, VillagerTradeApplier, AutoCloseable {

    /** Collector identity (aligned with {@code VillagerTradeCandidatePlan.DOMAIN}). */
    public static final String DOMAIN = VillagerTradeCandidatePlan.DOMAIN;

    /** Vanilla pool baseline captured on first touch (never mutated afterwards). */
    private volatile Map<VillagerProfession, Int2ObjectMap<VillagerTrades.ItemListing[]>> originalTrades;
    private volatile Int2ObjectMap<VillagerTrades.ItemListing[]> originalWanderingTrades;
    /** Registry epoch of the captured baseline (bumped when the server instance changes). */
    private long registryEpoch = -1L;
    private volatile MinecraftServer boundServer;
    private volatile VillagerTradeSetSnapshot committedSnapshot = VillagerTradeSetSnapshot.EMPTY;
    private List<VillagerTradeDeclaration> committedDeclarations = List.of();
    private final Set<VillagerTrades.ItemListing> injectedListings =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final VillagerTradeDomainState state = new VillagerTradeDomainState(adapterId(), true);
    private volatile Diagnostics lastDiagnostics = new Diagnostics(Outcome.INITIAL, "none", 0, 0, List.of(), null);

    public VillagerTradeDomainOwner() {
    }

    /** Domain bookkeeping installed into the query facade by the platform assembly. */
    public VillagerTradeDomainState state() {
        return state;
    }

    /** Binds the running server (pools die with the instance, so the baseline is re-captured). */
    public void bindServer(MinecraftServer server) {
        this.boundServer = server;
    }

    /** Drops the server binding and the pool baseline (a new server instance starts from vanilla). */
    public void clearServer() {
        if (originalTrades != null) {
            setStaticField(TRADES_FIELD, "TRADES", originalTrades);
        }
        if (originalWanderingTrades != null) {
            setStaticField(WANDERING_TRADER_TRADES_FIELD, "WANDERING_TRADER_TRADES", originalWanderingTrades);
        }
        this.boundServer = null;
        this.originalTrades = null;
        this.originalWanderingTrades = null;
        this.committedSnapshot = VillagerTradeSetSnapshot.EMPTY;
        committedDeclarations = List.of();
        injectedListings.clear();
        state.reset();
    }

    /** Replays the accepted listings after NeoForge rebuilds its mutable pools at NORMAL priority. */
    public void replayAfterResourceReload() {
        if (boundServer == null || !state.hasCommittedRecords()) return;
        originalTrades = copyPools(VillagerTrades.TRADES);
        originalWanderingTrades = copyLevels(VillagerTrades.WANDERING_TRADER_TRADES);
        registryEpoch++;
        try {
            preflight(committedDeclarations);
            apply(committedDeclarations, Set.of());
            state.refreshSnapshot(committedSnapshot);
        } catch (RuntimeException | Error failure) {
            state.invalidateSnapshot("trade-resource-replay-failed");
            NekoJS.LOGGER.error("[NEKO-4041] Villager trade replay failed after resource reload; "
                    + "committed snapshot is unavailable", failure);
        }
    }

    private Map<VillagerProfession, Int2ObjectMap<VillagerTrades.ItemListing[]>> copyPools(
            Map<VillagerProfession, Int2ObjectMap<VillagerTrades.ItemListing[]>> pools) {
        var copy = new HashMap<VillagerProfession, Int2ObjectMap<VillagerTrades.ItemListing[]>>();
        pools.forEach((profession, levels) -> copy.put(profession, copyLevels(levels)));
        return copy;
    }

    private Int2ObjectMap<VillagerTrades.ItemListing[]> copyLevels(Int2ObjectMap<VillagerTrades.ItemListing[]> levels) {
        var copy = new Int2ObjectOpenHashMap<VillagerTrades.ItemListing[]>();
        levels.int2ObjectEntrySet().forEach(entry -> copy.put(entry.getIntKey(), Arrays.stream(entry.getValue())
                .filter(listing -> !injectedListings.contains(listing)).toArray(VillagerTrades.ItemListing[]::new)));
        return copy;
    }

    // ---- CandidateDomainCollector (DOMAIN_PLAN phase) ----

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
        VillagerTradeCandidatePlan plan = new VillagerTradeCandidatePlan(this, state);
        // The initial server resource reload can precede the running server and its trade pools.
        // Keep this candidate inert until applyInitialPlan runs after the server is ready.
        if (boundServer == null) {
            handle.registerPlan(plan);
            return;
        }
        handle.dispatch(ServerEvents.TRADE_DECLARATION, new VillagerTradeDeclarationEventJS(plan));
        handle.dispatch(ServerEvents.TRADE_RELOAD,
                new VillagerTradeReloadEventJS(plan, state.committedSnapshot()));
        handle.registerPlan(plan);
    }

    /** Initial generation (server start): collect from the active bus, then preflight + apply. */
    public void applyInitialPlan(MinecraftServer server) {
        bindServer(server);
        VillagerTradeCandidatePlan plan = new VillagerTradeCandidatePlan(this, state);
        try {
            ServerEvents.TRADE_DECLARATION.post(new VillagerTradeDeclarationEventJS(plan));
            ServerEvents.TRADE_RELOAD.post(new VillagerTradeReloadEventJS(plan, state.committedSnapshot()));
        } catch (Throwable t) {
            rethrowIfFatal(t);
            lastDiagnostics = new Diagnostics(Outcome.COLLECTION_FAILED, "startup-dispatch",
                    0, 0, List.of(), String.valueOf(t));
            NekoJS.LOGGER.error("VillagerTrades: startup declaration dispatch failed; keeping existing trades", t);
            return;
        }
        try {
            plan.preflight();
        } catch (VillagerTradeUnavailableException unavailable) {
            lastDiagnostics = new Diagnostics(Outcome.UNAVAILABLE, "startup",
                    plan.declarations().size(), 0, List.of(), unavailable.reason());
            NekoJS.LOGGER.error("VillagerTrades: trade registry mutation is unavailable at startup ({})",
                    unavailable.reason());
            return;
        } catch (Throwable rejected) {
            rethrowIfFatal(rejected);
            lastDiagnostics = new Diagnostics(Outcome.BLOCKED, "startup",
                    plan.declarations().size(), 0, List.of(), String.valueOf(rejected));
            NekoJS.LOGGER.error("VillagerTrades: startup batch rejected as a whole (keeping existing trades): {}",
                    String.valueOf(rejected));
            return;
        }
        try {
            plan.publish();
            int applied = committedSnapshot.total();
            lastDiagnostics = new Diagnostics(applied == 0 ? Outcome.RESTORED : Outcome.APPLIED, "startup",
                    plan.declarations().size(), applied, committedSnapshot.tradeSetIds(), null);
            if (applied > 0) {
                NekoJS.LOGGER.info("VillagerTrades: committed {} trade declaration(s) across {} pool(s) at startup",
                        applied, committedSnapshot.tradeSetIds().size());
            }
        } catch (Throwable failure) {
            rethrowIfFatal(failure);
            lastDiagnostics = new Diagnostics(Outcome.RECOVERY_FAILED, "startup",
                    plan.declarations().size(), 0, List.of(), String.valueOf(failure));
            NekoJS.LOGGER.error("VillagerTrades: startup apply failed; registry state is reported as failed, not active",
                    failure);
        }
    }

    // ---- VillagerTradeApplier: joint preflight / apply ----

    @Override
    public String adapterId() {
        return "1.21.1-classic-pools";
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public void preflight(List<VillagerTradeDeclaration> declarations) {
        snapshotOriginals();
        for (VillagerTradeDeclaration declaration : declarations) {
            Target target = targetOf(declaration.tradeSetId());
            if (target.wandering()) {
                if (!originalWanderingTrades.containsKey(target.level())) {
                    throw new IllegalArgumentException(
                            "Unknown wandering trader pool: " + declaration.tradeSetId());
                }
            } else {
                VillagerProfession profession = BuiltInRegistries.VILLAGER_PROFESSION.getOptional(target.professionId()).orElse(null);
                if (profession == null) {
                    throw new IllegalArgumentException("[NEKO-4045] Unknown profession: " + declaration.tradeSetId());
                }
                Int2ObjectMap<VillagerTrades.ItemListing[]> levels = originalTrades.get(profession);
                if (levels == null || levels.get(target.level()) == null) {
                    throw new IllegalArgumentException("Unknown trade pool level: " + declaration.tradeSetId());
                }
            }
            resolveItem(declaration.wantsId());
            if (declaration.additionalWantsId() != null) {
                resolveItem(declaration.additionalWantsId());
            }
            resolveItem(declaration.givesId());
        }
    }

    /**
     * Commit point: restore the captured vanilla pools, then append the whole declaration list
     * to fresh copies. The shared plan retains omitted listings until explicitly retired.
     */
    @Override
    public void apply(List<VillagerTradeDeclaration> declarations, Set<String> obsoleteTradeSets) {
        snapshotOriginals();
        Map<String, Integer> appliedCounts = new LinkedHashMap<>();
        Map<VillagerProfession, List<VillagerTradeDeclaration>> byProfession = new LinkedHashMap<>();
        Int2ObjectMap<List<VillagerTradeDeclaration>> wandering = new Int2ObjectOpenHashMap<>();
        var nextOwned = Collections.newSetFromMap(new IdentityHashMap<VillagerTrades.ItemListing, Boolean>());
        for (VillagerTradeDeclaration declaration : declarations) {
            Target target = targetOf(declaration.tradeSetId());
            if (target.wandering()) {
                wandering.computeIfAbsent(target.level(), level -> new ArrayList<>()).add(declaration);
            } else {
                VillagerProfession profession = BuiltInRegistries.VILLAGER_PROFESSION.getOptional(target.professionId()).orElse(null);
                if (profession == null) {
                    throw new IllegalStateException("profession vanished between preflight and apply: "
                            + declaration.tradeSetId());
                }
                byProfession.computeIfAbsent(profession, key -> new ArrayList<>()).add(declaration);
            }
        }

        Map<VillagerProfession, Int2ObjectMap<VillagerTrades.ItemListing[]>> nextTrades = new HashMap<>(originalTrades);
        if (!byProfession.isEmpty()) {
            for (Map.Entry<VillagerProfession, List<VillagerTradeDeclaration>> entry : byProfession.entrySet()) {
                Int2ObjectMap<VillagerTrades.ItemListing[]> levels = nextTrades.get(entry.getKey());
                if (levels == null) {
                    throw new IllegalStateException("profession has no trade pools: " + entry.getKey());
                }
                Int2ObjectMap<VillagerTrades.ItemListing[]> nextLevels = new Int2ObjectOpenHashMap<>(levels);
                for (VillagerTradeDeclaration declaration : entry.getValue()) {
                    int level = targetOf(declaration.tradeSetId()).level();
                    VillagerTrades.ItemListing[] base = nextLevels.get(level);
                    var listing = buildListing(declaration);
                    nextOwned.add(listing);
                    nextLevels.put(level, append(base, listing));
                    appliedCounts.merge(declaration.tradeSetId(), 1, Integer::sum);
                }
                nextTrades.put(entry.getKey(), nextLevels);
            }
        }

        Int2ObjectMap<VillagerTrades.ItemListing[]> nextWandering = new Int2ObjectOpenHashMap<>(originalWanderingTrades);
        if (!wandering.isEmpty()) {
            for (Int2ObjectMap.Entry<List<VillagerTradeDeclaration>> entry : wandering.int2ObjectEntrySet()) {
                VillagerTrades.ItemListing[] base = nextWandering.get(entry.getIntKey());
                if (base == null) {
                    throw new IllegalStateException("wandering trader has no level " + entry.getIntKey() + " pool");
                }
                VillagerTrades.ItemListing[] extended = base;
                for (VillagerTradeDeclaration declaration : entry.getValue()) {
                    var listing = buildListing(declaration);
                    nextOwned.add(listing);
                    extended = append(extended, listing);
                    appliedCounts.merge(declaration.tradeSetId(), 1, Integer::sum);
                }
                nextWandering.put(entry.getIntKey(), extended);
            }
        }

        var tradesBefore = VillagerTrades.TRADES;
        var wanderingBefore = VillagerTrades.WANDERING_TRADER_TRADES;
        try {
            // NeoForge rebuilds these pools in place when tags are updated.
            setStaticField(TRADES_FIELD, "TRADES", nextTrades);
            setStaticField(WANDERING_TRADER_TRADES_FIELD, "WANDERING_TRADER_TRADES", nextWandering);
        } catch (RuntimeException | Error failure) {
            try {
                setStaticField(TRADES_FIELD, "TRADES", tradesBefore);
                setStaticField(WANDERING_TRADER_TRADES_FIELD, "WANDERING_TRADER_TRADES", wanderingBefore);
            } catch (RuntimeException | Error rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
                state.invalidateSnapshot("trade-rollback-failed");
            }
            throw failure;
        }
        injectedListings.clear();
        injectedListings.addAll(nextOwned);
        committedDeclarations = List.copyOf(declarations);
        committedSnapshot = VillagerTradeSetSnapshot.of(registryEpoch, appliedCounts);
        if (!obsoleteTradeSets.isEmpty()) {
            NekoJS.LOGGER.info("VillagerTrades: {} pool(s) explicitly released by script declaration",
                    obsoleteTradeSets.size());
        }
    }

    @Override
    public VillagerTradeSetSnapshot committedSnapshot() {
        return committedSnapshot;
    }

    private void snapshotOriginals() {
        if (originalTrades == null) {
            originalTrades = copyPools(VillagerTrades.TRADES);
            registryEpoch = Math.max(registryEpoch, 0L) + 1L;
        }
        if (originalWanderingTrades == null) {
            originalWanderingTrades = copyLevels(VillagerTrades.WANDERING_TRADER_TRADES);
        }
    }

    private static VillagerTrades.ItemListing[] append(VillagerTrades.ItemListing[] base,
            VillagerTrades.ItemListing listing) {
        VillagerTrades.ItemListing[] extended = new VillagerTrades.ItemListing[base.length + 1];
        System.arraycopy(base, 0, extended, 0, base.length);
        extended[base.length] = listing;
        return extended;
    }

    private static VillagerTrades.ItemListing buildListing(VillagerTradeDeclaration declaration) {
        Item wants = resolveItem(declaration.wantsId());
        Item gives = resolveItem(declaration.givesId());
        Item additional = declaration.additionalWantsId() == null
                ? null : resolveItem(declaration.additionalWantsId());
        return new NekoTradeListing(wants, declaration.wantsCount(), additional,
                declaration.additionalWantsCount(), gives, declaration.givesCount(),
                declaration.maxUses(), declaration.xp(), (float) declaration.priceMultiplier());
    }

    private static Item resolveItem(String itemId) {
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        Item item = id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null) {
            throw new IllegalArgumentException("Unknown item: " + itemId);
        }
        return item;
    }

    /** Parsed trade set id: profession pool or wandering trader pool. */
    private record Target(ResourceLocation professionId, int level, boolean wandering) {
    }

    private static Target targetOf(String tradeSetId) {
        ResourceLocation id = ResourceLocation.tryParse(tradeSetId);
        if (id == null || !id.getPath().contains("/")) {
            throw new IllegalArgumentException("Trade set id must look like '<profession>/level_<n>': " + tradeSetId);
        }
        String path = id.getPath();
        int slash = path.lastIndexOf('/');
        String poolText = path.substring(slash + 1).toLowerCase(Locale.ROOT);
        int level = switch (poolText) {
            case "level_1", "buying", "common" -> 1;
            case "level_2", "uncommon", "rare" -> 2;
            default -> {
                if (poolText.startsWith("level_")) {
                    try {
                        yield Integer.parseInt(poolText.substring("level_".length()));
                    } catch (NumberFormatException ignored) {
                        yield -1;
                    }
                }
                yield -1;
            }
        };
        if (level < 1) {
            throw new IllegalArgumentException("Cannot parse a trade pool level from '" + tradeSetId + "'");
        }
        String professionPath = path.substring(0, slash);
        ResourceLocation professionId = ResourceLocation.tryParse(id.getNamespace() + ":" + professionPath);
        if (professionId == null) {
            throw new IllegalArgumentException("Invalid profession id in '" + tradeSetId + "'");
        }
        return new Target(professionId, level, professionPath.equals("wandering_trader"));
    }

    /** Vanilla-shaped listing backed by a declaration (built lazily per restock, like vanilla). */
    private static final class NekoTradeListing implements VillagerTrades.ItemListing {
        private final Item wants;
        private final int wantsCount;
        private final Item additionalWants;
        private final int additionalWantsCount;
        private final Item gives;
        private final int givesCount;
        private final int maxUses;
        private final int xp;
        private final float priceMultiplier;

        NekoTradeListing(Item wants, int wantsCount, Item additionalWants, int additionalWantsCount,
                Item gives, int givesCount, int maxUses, int xp, float priceMultiplier) {
            this.wants = wants;
            this.wantsCount = wantsCount;
            this.additionalWants = additionalWants;
            this.additionalWantsCount = additionalWantsCount;
            this.gives = gives;
            this.givesCount = givesCount;
            this.maxUses = maxUses;
            this.xp = xp;
            this.priceMultiplier = priceMultiplier;
        }

        @Override
        public MerchantOffer getOffer(Entity entity, RandomSource random) {
            Optional<ItemCost> additional = additionalWants == null
                    ? Optional.empty()
                    : Optional.of(new ItemCost(additionalWants, additionalWantsCount));
            return new MerchantOffer(
                    new ItemCost(wants, wantsCount),
                    additional,
                    new ItemStack(gives, givesCount),
                    maxUses,
                    xp,
                    priceMultiplier);
        }
    }

    // ---- diagnostics / lifecycle ----

    public Diagnostics lastDiagnostics() {
        return lastDiagnostics;
    }

    /** Root close: restores the captured vanilla pools and clears all records. */
    @Override
    public void close() {
        try {
            if (originalTrades != null) {
                setStaticField(TRADES_FIELD, "TRADES", originalTrades);
            }
            if (originalWanderingTrades != null) {
                setStaticField(WANDERING_TRADER_TRADES_FIELD, "WANDERING_TRADER_TRADES", originalWanderingTrades);
            }
        } catch (Throwable t) {
            rethrowIfFatal(t);
            NekoJS.LOGGER.warn("VillagerTrades: restoring trade pools during root close failed", t);
        } finally {
            originalTrades = null;
            originalWanderingTrades = null;
            registryEpoch = -1L;
            committedSnapshot = VillagerTradeSetSnapshot.EMPTY;
            committedDeclarations = List.of();
            injectedListings.clear();
            boundServer = null;
            state.reset();
            VillagerTradesFacade.uninstall(state);
        }
    }

    private static void rethrowIfFatal(Throwable t) {
        if (t instanceof VirtualMachineError error) {
            throw error;
        }
        if (t instanceof ThreadDeath death) {
            throw death;
        }
    }

    /** Domain outcomes (same vocabulary as the 26.x owner). */
    public enum Outcome {
        INITIAL,
        APPLIED,
        RESTORED,
        BLOCKED,
        UNAVAILABLE,
        COLLECTION_FAILED,
        RECOVERY_FAILED
    }

    /** Last collection/commit outcome (public observation surface). */
    public record Diagnostics(Outcome outcome, String source, int declared, int applied,
                              List<String> tradeSets, String detail) {
    }

    @SuppressWarnings("removal")
    private static final Unsafe UNSAFE = loadUnsafe();
    private static final Field TRADES_FIELD = loadField(VillagerTrades.class, "TRADES");
    private static final Field WANDERING_TRADER_TRADES_FIELD = loadField(VillagerTrades.class, "WANDERING_TRADER_TRADES");

    @SuppressWarnings("removal")
    private static Unsafe loadUnsafe() {
        try {
            Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            return (Unsafe) unsafeField.get(null);
        } catch (Exception e) {
            return null;
        }
    }

    private static Field loadField(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Exception e) {
            return null;
        }
    }

    /** Replaces a static pool field (vanilla declares them final; the port needs the swap). */
    @SuppressWarnings("removal")
    private static void setStaticField(Field field, String name, Object value) {
        if (field == null || UNSAFE == null) {
            throw new IllegalStateException("[NEKO-4046] Villager trade pool replacement failed: VillagerTrades." + name);
        }
        try {
            UNSAFE.putObject(UNSAFE.staticFieldBase(field), UNSAFE.staticFieldOffset(field), value);
        } catch (Exception e) {
            throw new IllegalStateException("[NEKO-4046] Villager trade pool replacement failed: VillagerTrades." + name, e);
        }
    }
}
