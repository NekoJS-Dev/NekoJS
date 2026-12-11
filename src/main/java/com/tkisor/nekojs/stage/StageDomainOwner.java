package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.inject.PlayerExtension;
import com.tkisor.nekojs.api.stage.StableStageGatesEvent;
import com.tkisor.nekojs.api.stage.StageCustomizeEvent;
import com.tkisor.nekojs.api.stage.StageDefinition;
import com.tkisor.nekojs.api.stage.StageEvents;
import com.tkisor.nekojs.api.stage.StagePlayerRef;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.bindings.event.ServerEvents;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.PackActivationCoordinator;
import com.tkisor.nekojs.core.stage.StagePlayerRefAdapter;
import com.tkisor.nekojs.core.stage.StageRuntimeBridge;
import com.tkisor.nekojs.core.stage.StageStore;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import com.tkisor.nekojs.core.stage.gate.InlineRecipeStageRegistry;
import com.tkisor.nekojs.core.stage.gate.StageCandidatePlan;
import com.tkisor.nekojs.core.stage.gate.StageRegistryAccess;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.network.ClientDataSyncPacket;
import com.tkisor.nekojs.network.PlayPacketDispatchers;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/// Shared server-side domain owner coordinating stage persistence ([StageStore]),
/// transactional `StageEvents.customize` and `StageEvents.gates` candidate collection,
/// inline recipe stage merges, client gate summary broadcasts, and periodic player gate enforcement.
public final class StageDomainOwner implements CandidateDomainCollector, AutoCloseable {

    /// Domain identifier matching [StageCandidatePlan#DOMAIN].
    public static final String DOMAIN = StageCandidatePlan.DOMAIN;

    private static final AtomicBoolean HOST_RESOLVER_REGISTERED = new AtomicBoolean(false);
    private static volatile @Nullable StageDomainOwner CURRENT;
    private static volatile CompiledStageGateSnapshot ACTIVE_SNAPSHOT = CompiledStageGateSnapshot.EMPTY;

    static {
        registerHostResolverOnce();
    }

    private final MinecraftStageRegistryAccess registryAccess = new MinecraftStageRegistryAccess();
    private final StageResourceReloadCoordinator reloadCoordinator = new StageResourceReloadCoordinator();
    private final StageRegionGuard regionGuard = new StageRegionGuard();
    private final Runnable inlineRecipeListener;

    private volatile @Nullable MinecraftServer boundServer;
    private volatile @Nullable StageStore store;
    private volatile CompiledStageGateSnapshot baseSnapshot;
    private volatile CompiledStageGateSnapshot snapshot;
    private @Nullable String broadcastGateBaseline;
    private boolean worldPlanPublished;
    private @Nullable CandidateRecipeReplay.AcceptedTable acceptedRecipes;
    private @Nullable BootstrapStagePlan bootstrapPlan;

    private record BootstrapStagePlan(RecipeManager manager, List<StageDefinition> definitions) {
    }

    /// Creates a new stage domain owner and installs it as the active owner instance.
    public StageDomainOwner() {
        this.baseSnapshot = CompiledStageGateSnapshot.EMPTY;
        this.snapshot = CompiledStageGateSnapshot.EMPTY;
        ACTIVE_SNAPSHOT = CompiledStageGateSnapshot.EMPTY;
        CURRENT = this;
        this.inlineRecipeListener = () -> refreshInlineRecipesAndSync(this.boundServer);
        InlineRecipeStageRegistry.SHARED.onUpdated(this.inlineRecipeListener);
    }

    public void bindReloadRoot(NekoRuntimeRoot root) {
        this.reloadCoordinator.bindReloadRoot(root);
    }

    public void trackResourceAttempt(
            ResourceManager source,
            ReloadableServerResources incoming,
            Executor apply,
            RegistryAccess registries
    ) {
        this.reloadCoordinator.trackResourceAttempt(source, incoming, apply, registries);
    }

    public void dispatchResourceScripts(
            ReloadableServerResources incoming,
            Consumer<PackActivationCoordinator.PreparedReload> dispatch
    ) {
        this.reloadCoordinator.dispatchResourceScripts(incoming, dispatch);
    }

    public void abortResourceLoad(ResourceManager source) {
        this.reloadCoordinator.abortResourceLoad(source);
    }

    public void abortResourceBinding(ReloadableServerResources incoming) {
        this.reloadCoordinator.abortResourceBinding(incoming);
    }

    public boolean finishResourceScripts(ReloadableServerResources incoming, RecipeManager manager) {
        return this.reloadCoordinator.finishResourceScripts(
                incoming, manager, this.boundServer, this::restoreAcceptedRecipes);
    }

    private void restoreAcceptedRecipes(RecipeManager manager) {
        var accepted = this.acceptedRecipes;
        if (accepted == null) {
            return;
        }
        if (!(manager instanceof CandidateRecipeReplay replay)) {
            NekoJS.LOGGER.error(
                    "[NEKO-4071] Accepted script recipes could not be retained: incoming recipe manager has no replay adapter");
            return;
        }
        try {
            replay.nekojs$restoreAcceptedTable(accepted);
        } catch (RuntimeException incompatible) {
            NekoJS.LOGGER.error(
                    "[NEKO-4071] Accepted script recipes are incompatible with the installed native registries; keeping the native recipe table",
                    incompatible
            );
        }
    }

    private static void registerHostResolverOnce() {
        if (HOST_RESOLVER_REGISTERED.compareAndSet(false, true)) {
            StagePlayerRefAdapter.registerHostResolver(host -> {
                if (!(host instanceof Player player)) {
                    return null;
                }
                if (StageGateEnforcer.isFakePlayer(player)) {
                    return StagePlayerRef.FAKE;
                }
                if (player.level().isClientSide()) {
                    return StagePlayerRef.client(player.getStringUUID(), player.getScoreboardName());
                }
                return StagePlayerRef.of(player.getStringUUID(), player.getScoreboardName());
            });
        }
    }

    /// Returns the currently active [StageDomainOwner], or `null` if closed/unregistered.
    public static @Nullable StageDomainOwner current() {
        return CURRENT;
    }

    /// Returns the currently active compiled stage gate snapshot (never `null`).
    public static CompiledStageGateSnapshot activeSnapshot() {
        StageDomainOwner owner = CURRENT;
        return owner != null ? owner.snapshot : ACTIVE_SNAPSHOT;
    }

    /// Returns the active world-backed [StageStore], or the fallback in-memory bridge store.
    public static StageStore activeStore() {
        StageDomainOwner owner = CURRENT;
        if (owner != null) {
            StageStore bound = owner.store;
            if (bound != null) {
                return bound;
            }
        }
        return StageRuntimeBridge.store();
    }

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
        if (handle.scriptType() != ScriptType.SERVER) {
            return;
        }
        StageCustomizeEvent customizeEvent = new StageCustomizeEvent();
        StableStageGatesEvent gatesEvent = new StableStageGatesEvent();
        handle.dispatch(StageEvents.CUSTOMIZE, customizeEvent);
        handle.dispatch(StageEvents.GATES, gatesEvent);

        MinecraftServer server = this.boundServer;
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException("[NEKO-4071] Stage and recipe collection must run on the server owner thread");
        }
        var incoming = this.reloadCoordinator.currentIncomingResources();
        RecipeManager manager = incoming != null ? incoming.recipes() : server == null ? null : server.getRecipeManager();
        RegistryAccess candidateRegistries = incoming != null ? incoming.registries()
                : server == null ? this.registryAccess.boundRegistries() : server.registryAccess();
        if ((incoming != null || server != null) && !(manager instanceof CandidateRecipeReplay)) {
            throw new IllegalStateException("[NEKO-4071] The live recipe manager cannot collect transactional recipe declarations");
        }
        CandidateRecipeReplay.Prepared recipes = manager instanceof CandidateRecipeReplay replay
                ? replay.nekojs$prepareScriptReplay(event -> handle.dispatch(ServerEvents.RECIPES, event))
                : null;
        var inline = new InlineRecipeStageRegistry();
        inline.replaceSnapshot(recipes == null ? InlineRecipeStageRegistry.SHARED.snapshot() : recipes.stages(), false);
        StageCandidatePlan plan = new StageCandidatePlan(
                null,
                null,
                null,
                activeStore(),
                inline,
                recipes == null ? this.registryAccess
                        : this.registryAccess.withRecipeDescriptors(candidateRegistries, recipes.descriptors()),
                (definitions, compiled) -> {
                    if (recipes != null) {
                        recipes.publish().run();
                        this.acceptedRecipes = recipes.table();
                        if (server == null && incoming != null) {
                            this.bootstrapPlan = new BootstrapStagePlan(manager, definitions);
                        }
                        this.registryAccess.bindRegistries(candidateRegistries);
                        this.registryAccess.bindRecipeDescriptors(recipes.descriptors());
                        InlineRecipeStageRegistry.SHARED.replaceSnapshot(recipes.stages(), false);
                    }
                    installSnapshot(compiled);
                }
        );
        try {
            populateCandidatePlan(plan, customizeEvent, gatesEvent);
        } catch (Exception failure) {
            plan.fail(failure.getMessage() != null ? failure.getMessage() : failure.toString(), failure);
        }
        handle.registerPlan(new CandidateStatePlan() {
            @Override
            public String domain() {
                return plan.domain();
            }

            @Override
            public void preflight() {
                plan.preflight();
            }

            @Override
            public void publish() {
                plan.publish();
            }

            @Override
            public void discard() {
                plan.discard();
            }

            @Override
            public void afterCommit() {
                try {
                    if (recipes != null) {
                        recipes.afterCommit().accept(incoming == null ? server : null);
                    }
                } finally {
                    broadcastGateSummary(server, snapshot);
                }
            }
        });
    }

    /// Collects, preflights, and publishes the initial stage customization and gate plan against
    /// active listeners once server registries and world stage storage are bound.
    public void applyInitialPlan(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        this.boundServer = server;
        this.registryAccess.bindRegistries(server.registryAccess());
        var manager = server.getRecipeManager();
        if (manager instanceof CandidateRecipeReplay replay) {
            this.registryAccess.bindRecipeDescriptors(replay.nekojs$recipeDescriptors());
        }
        var inline = new InlineRecipeStageRegistry();
        inline.replaceSnapshot(InlineRecipeStageRegistry.SHARED.snapshot(), false);

        NekoRuntimeRoot root = this.reloadCoordinator.reloadRoot();
        StageCustomizeEvent customizeEvent = new StageCustomizeEvent();
        StableStageGatesEvent gatesEvent = new StableStageGatesEvent();
        try {
            StageEvents.CUSTOMIZE.postForCollection(customizeEvent);
            StageEvents.GATES.postForCollection(gatesEvent);
        } catch (Exception failure) {
            if (root != null) {
                root.errorTracker().recordCallbackError(ScriptType.SERVER, "stage_startup_dispatch", failure);
            }
            NekoJS.LOGGER.error("[NEKO-4071] Stage startup collection dispatch failed; retaining previous gates", failure);
            return;
        }

        StageCandidatePlan plan = new StageCandidatePlan(
                null,
                null,
                null,
                activeStore(),
                inline,
                this.registryAccess,
                this::onPlanCommitted
        );
        try {
            populateCandidatePlan(plan, customizeEvent, gatesEvent);
            plan.preflight();
            plan.publish();
        } catch (Exception failure) {
            if (root != null) {
                root.errorTracker().recordCallbackError(ScriptType.SERVER, "stage_startup_plan", failure);
            }
            NekoJS.LOGGER.error("[NEKO-4071] Stage plan rejected at server startup; retaining previous gates", failure);
        }
    }

    /// Binds the server's world stage directory and registry access, creates and installs the world
    /// [StageStore], and applies the initial stage plan.
    public void onServerAboutToStart(MinecraftServer server) {
        bindServer(server);
        if (!worldPlanPublished) {
            applyInitialPlan(server);
        }
    }

    public void bindServer(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        if (boundServer == server && store != null) {
            return;
        }
        this.worldPlanPublished = false;
        CURRENT = this;
        this.boundServer = server;
        this.regionGuard.clear();
        StageFeedbackThrottler.clearCooldowns();

        Path stageDir = server.getWorldPath(LevelResource.ROOT).resolve("nekojs").resolve("stages");
        this.registryAccess.bindRegistries(server.registryAccess());

        MinecraftStagePlatformHooks hooks = new MinecraftStagePlatformHooks(
                server,
                StageDomainOwner::activeSnapshot,
                StageDomainOwner::activeStore
        );
        StageStore worldStore = new StageStore(stageDir, hooks);
        BootstrapStagePlan initial = this.bootstrapPlan;
        this.bootstrapPlan = null;
        if (initial != null && initial.manager() == server.getRecipeManager()) {
            worldStore.setDefinitions(initial.definitions());
            this.worldPlanPublished = true;
        }
        this.store = worldStore;
        StageRuntimeBridge.install(worldStore, id -> activeSnapshot().requiredStagesForItem(id));
    }

    /// Flushes all dirty server and player stage data before the server shuts down.
    public void onServerStopping(MinecraftServer server) {
        flushStore(this.store, "Failed to save stage store while server is stopping");
    }

    /// Unbinds server state, flushes any remaining dirty stage files, and resets the runtime bridge.
    public void onServerStopped() {
        this.reloadCoordinator.closeResourceAttempts();
        StageStore previousStore = this.store;
        flushStore(previousStore, "Failed to flush stage store on server stop");
        this.store = null;
        this.boundServer = null;
        this.broadcastGateBaseline = null;
        this.worldPlanPublished = false;
        this.acceptedRecipes = null;
        this.bootstrapPlan = null;
        this.registryAccess.bindRegistries(null);
        this.registryAccess.bindRecipeDescriptors(null);
        InlineRecipeStageRegistry.SHARED.replaceSnapshot(Map.of(), false);
        this.regionGuard.clear();
        StageFeedbackThrottler.clearCooldowns();

        StageRuntimeBridge.uninstall(previousStore);
        this.baseSnapshot = CompiledStageGateSnapshot.EMPTY;
        this.snapshot = CompiledStageGateSnapshot.EMPTY;
        ACTIVE_SNAPSHOT = CompiledStageGateSnapshot.EMPTY;
    }

    /// Convenience overload accepting the stopped server instance.
    public void onServerStopped(@Nullable MinecraftServer server) {
        onServerStopped();
    }

    /// Advances server and player temporary stage timers, runs `StageDefinition.everyTick()`
    /// callbacks (via [StageStore#tickServer()]), and enforces periodic inventory, equipment,
    /// mob effect, and spatial region gates every 10 ticks.
    public void onServerTickPost(MinecraftServer server) {
        StageStore currentStore = activeStore();
        // StageStore.tickServer() advances countdowns and dispatches StageDefinition.everyTick() callbacks.
        currentStore.tickServer();

        if (server.getTickCount() % 10 != 0 || server.getPlayerList() == null) {
            return;
        }

        CompiledStageGateSnapshot currentSnapshot = activeSnapshot();
        if (currentSnapshot == CompiledStageGateSnapshot.EMPTY) {
            return;
        }
        StageReadView serverView = currentStore.serverHandle();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!PeriodicStageEnforcer.isGateEnforcedPlayer(player)) {
                continue;
            }
            PeriodicStageEnforcer.enforcePlayer(player, currentSnapshot, serverView, this.regionGuard);
        }
    }

    /// Loads the joining player's stage bucket and sends a full stage + gate snapshot.
    public void onPlayerJoin(ServerPlayer player) {
        if (StageGateEnforcer.isFakePlayer(player)) {
            return;
        }
        StageStore currentStore = activeStore();
        currentStore.onPlayerJoin(player.getStringUUID(), player.getScoreboardName());

        StageReadView playerView = ((PlayerExtension) player).neko$getStages();
        StageReadView serverView = currentStore.serverHandle();
        this.regionGuard.recordInitialSafePosition(player, activeSnapshot(), playerView, serverView);
    }

    /// Flushes dirty stage data and clears cached spatial/cooldown state when a player disconnects.
    public void onPlayerLeave(ServerPlayer player) {
        this.regionGuard.remove(player.getUUID());
        StageFeedbackThrottler.clearCooldownsFor(player.getUUID());
        StageStore currentStore = this.store;
        if (currentStore != null && !StageGateEnforcer.isFakePlayer(player)) {
            try {
                currentStore.onPlayerLeave(player.getStringUUID());
            } catch (UncheckedIOException | IllegalStateException failure) {
                NekoJS.LOGGER.error(
                        "[NEKO-4072] Failed to save stage data for disconnecting player {}",
                        player.getScoreboardName(),
                        failure
                );
            }
        }
    }

    /// Resynchronizes stage and gate state to a newly respawned player entity.
    public void onPlayerRespawn(ServerPlayer player) {
        if (StageGateEnforcer.isFakePlayer(player)) {
            return;
        }
        this.regionGuard.remove(player.getUUID());
        activeStore().onPlayerJoin(player.getStringUUID(), player.getScoreboardName());
    }

    /// Re-merges [InlineRecipeStageRegistry#SHARED] into the active gate snapshot and
    /// broadcasts the updated viewer gate summary to online players.
    public void refreshInlineRecipesAndSync(
            @Nullable MinecraftServer server,
            List<StageRegistryAccess.RecipeDescriptor> descriptors
    ) {
        this.registryAccess.bindRecipeDescriptors(descriptors);
        refreshInlineRecipesAndSync(server);
    }

    public void refreshInlineRecipesAndSync(@Nullable MinecraftServer server) {
        CompiledStageGateSnapshot merged = this.baseSnapshot.withInlineRecipes(
                InlineRecipeStageRegistry.SHARED.snapshot(), this.registryAccess
        );
        this.snapshot = merged;
        ACTIVE_SNAPSHOT = merged;

        MinecraftServer targetServer = server != null ? server : this.boundServer;
        broadcastGateSummary(targetServer, merged);
    }

    public static boolean rejectRegionMovement(ServerPlayer player, double x, double y, double z) {
        StageDomainOwner owner = current();
        if (owner == null || !PeriodicStageEnforcer.isGateEnforcedPlayer(player)) {
            return false;
        }
        NekoId dimension = MinecraftStageRegistryAccess.dimensionId(player.level());
        if (dimension == null) {
            return false;
        }
        CompiledStageGateSnapshot snapshot = activeSnapshot();
        if (!snapshot.hasRegionRules(dimension)) {
            return false;
        }
        StageReadView playerView = ((PlayerExtension) player).neko$getStages();
        StageReadView serverView = activeStore().serverHandle();
        return owner.regionGuard.rejectRegionMovement(player, x, y, z, dimension, snapshot, playerView, serverView);
    }

    @Override
    public void close() {
        InlineRecipeStageRegistry.SHARED.removeListener(this.inlineRecipeListener);
        onServerStopped();
        if (CURRENT == this) {
            CURRENT = null;
        }
    }

    private void onPlanCommitted(List<StageDefinition> definitions, CompiledStageGateSnapshot compiled) {
        StageStore currentStore = activeStore();
        currentStore.setDefinitions(definitions);
        installSnapshot(compiled);
        broadcastGateSummary(this.boundServer, compiled);
    }

    private void installSnapshot(CompiledStageGateSnapshot compiled) {
        this.baseSnapshot = compiled;
        this.worldPlanPublished = boundServer != null && store != null;
        this.snapshot = compiled;
        ACTIVE_SNAPSHOT = compiled;
    }

    private void broadcastGateSummary(
            @Nullable MinecraftServer server,
            CompiledStageGateSnapshot snapshot
    ) {
        if (server == null || server.getPlayerList() == null || server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }
        StageWireProtocol.GateUpdate update = StageWireProtocol.encodeGateUpdate(broadcastGateBaseline, snapshot);
        if (!update.message().isEmpty()) {
            PlayPacketDispatchers.get().sendToAllPlayers(
                    new ClientDataSyncPacket(StageWireProtocol.CHANNEL_KEY, update.message())
            );
        }
        broadcastGateBaseline = update.baseline();
    }

    private static void populateCandidatePlan(
            StageCandidatePlan plan,
            StageCustomizeEvent customizeEvent,
            StableStageGatesEvent gatesEvent
    ) {
        plan.addDefinitions(customizeEvent.buildDefinitions());
        plan.addDeclarations(gatesEvent.buildDeclarations());
        plan.addWhitelistedContainers(gatesEvent.whitelistedContainers());
        plan.addWhitelistedContainerSlots(gatesEvent.whitelistedContainerSlots());
    }

    private static void flushStore(@Nullable StageStore target, String errorMessage) {
        if (target == null) {
            return;
        }
        try {
            target.saveAll();
        } catch (UncheckedIOException | IllegalStateException failure) {
            NekoJS.LOGGER.error("[NEKO-4072] " + errorMessage, failure);
        }
    }
}
