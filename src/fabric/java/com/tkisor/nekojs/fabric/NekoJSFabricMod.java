package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.plugin.NekoRuntimeAccess;
import com.tkisor.nekojs.bindings.static_access.ScriptEventsJS;
import com.tkisor.nekojs.core.DefaultScriptEventBridge;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeAssembly;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.fabric.event.FabricBlockEventBindings;
import com.tkisor.nekojs.fabric.event.FabricCommandEventBindings;
import com.tkisor.nekojs.fabric.event.FabricEntityEventBindings;
import com.tkisor.nekojs.fabric.event.FabricLevelEventBindings;
import com.tkisor.nekojs.fabric.event.FabricPlayerEventBindings;
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings;
import com.tkisor.nekojs.platform.compat.ExactStackIngredient;
import com.tkisor.nekojs.platform.MinecraftIdCompat;
import com.tkisor.nekojs.platform.FabricPlatform;
import com.tkisor.nekojs.platform.NekoIdCompat;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.script.ScriptBootstrap;
import com.tkisor.nekojs.script.WorkspaceGenerator;
import com.tkisor.nekojs.stage.StageDomainOwner;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalog;
import com.tkisor.nekojs.authoring.AuthoringClientPlatform;
import com.tkisor.nekojs.authoring.MinecraftAuthoringControlHost;
import com.tkisor.nekojs.bindings.event.CapabilityEvents;
import com.tkisor.nekojs.bindings.event.GoalEvents;
import com.tkisor.nekojs.core.config.EngineConfigException;
import com.tkisor.nekojs.core.villager.VillagerTradesFacade;
import com.tkisor.nekojs.mixinjs.MixinPlatform;
import com.tkisor.nekojs.mixinjs.MixinWorkspace;
import com.tkisor.nekojs.wrapper.event.server.ModificationDomainOwner;
import com.tkisor.nekojs.wrapper.event.server.VillagerTradeDomainOwner;

/// Initializes the Fabric script runtime and applies registrations collected from startup scripts.
public final class NekoJSFabricMod extends NekoJS implements ModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("NekoJS-Fabric");

    /// Owned by this entry point and shared with Fabric callbacks through [#runtimeRootOrNull()].
    private static volatile NekoRuntimeRoot runtimeRoot;

    static NekoRuntimeRoot runtimeRootOrNull() {
        return runtimeRoot;
    }

    /// Flushes ready client timers on the client tick.
    public static void flushClientNodeTimers() {
        if (runtimeRoot != null) {
            runtimeRoot.flushReadyNodeTimers(ScriptType.CLIENT);
        }
    }

    static {
        Platform.init(new FabricPlatform());
        NekoIdCompat.init(new MinecraftIdCompat());
        // Supply Fabric registry and type metadata to Probe and the script workspace.
        NekoScriptCatalog.setPlatformProvider(new FabricCatalogPlatformProvider());
    }

    private final ScriptEventsJS scriptEventsRegistrar;

    public NekoJSFabricMod() {
        this(new ScriptEventsJS());
    }

    private NekoJSFabricMod(ScriptEventsJS scriptEventsRegistrar) {
        super(new DefaultScriptEventBridge(scriptEventsRegistrar));
        this.scriptEventsRegistrar = scriptEventsRegistrar;
    }

    @Override
    public void onInitialize() {
        LOGGER.info("NekoJS fabric entrypoint reached.");
        LOGGER.info("  platform: loader={} v{}, mc={}, dev={}, client={}",
                Platform.instance().getLoaderId(),
                Platform.instance().getLoaderVersion(),
                Platform.instance().getMcVersion(),
                Platform.instance().isDevelopment(),
                Platform.instance().isClient());
        // Registration epoch for a new boot: discard and report anything left over from the previous one.
        FabricRegistryAdapter.beginBoot();
        ExactStackIngredient.register();

        FabricBlockEventBindings.register();
        FabricEntityEventBindings.register();
        FabricLevelEventBindings.register();
        FabricCommandEventBindings.register();
        FabricPlayerEventBindings.registerLifecycle();
        FabricServerEventBindings.register(() -> {
            if (runtimeRoot != null) {
                runtimeRoot.reload(ScriptType.SERVER);
            }
        }, () -> runtimeRoot);
        FabricPackSync.registerServer();
        FabricPlayNetwork.registerServer();
        FabricPDataSync.registerServer();
        // Register argument types before the server builds its command tree.
        FabricArgumentTypes.register();
        FabricNekoJSCommands.registerCallback(NekoJSFabricMod::runtimeRootOrNull);
        initializeWorkspace();
        try {
            initializeScripts();
        } catch (EngineConfigException failure) {
            LOGGER.error("NekoJS script initialization stopped; correct the engine configuration and restart: {}", failure.getMessage());
            return;
        }
        FabricRegistryAdapter.onInitialize();
        CapabilityEvents.postAndApply();
        // Notify plugins only after registries and capabilities have been applied.
        NekoRuntimeAccess.get().fireAfterInit();
        LOGGER.info("NekoJS {} fabric bootstrap done (startup scripts loaded, registry drained).", NekoJS.MODID);
    }

    /// Prepares the script directories and default scripts before configuring the workspace.
    private static void initializeWorkspace() {
        NekoJSPaths paths = NekoJSPaths.get();
        paths.initFolders();
        ScriptBootstrap.generateDefaultScripts();
        paths.initFolders();
        WorkspaceGenerator.setupWorkspace();
    }

    /** Builds the engine using the shared {@code NekoRuntimeAssembly} and Fabric plugin discovery. */
    private void initializeScripts() {
        FabricPluginLoader.loadPlugins();
        runtimeRoot = NekoRuntimeAssembly.assemble(
                this.scriptEventBridge,
                this.scriptProperties,
                NekoJSBasePluginManager.getOwnedPlugins(),
                MixinWorkspace::prepare,
                pluginRuntime -> {
                    ((DefaultScriptEventBridge) this.scriptEventBridge).setPluginRuntime(pluginRuntime);
                    this.scriptEventsRegistrar.bindRuntime(pluginRuntime);
                }).root();
        MixinPlatform.install(runtimeRoot);
        runtimeRoot.installAuthoringControlHost(new MinecraftAuthoringControlHost(
                runtimeRoot, FabricServerEventBindings::currentServer,
                Platform.instance().isClient()
                        ? AuthoringClientPlatform.create(runtimeRoot) : null));
        runtimeRoot.registerDomainCollector(new ModificationDomainOwner());
        StageDomainOwner stageDomainOwner = new StageDomainOwner();
        stageDomainOwner.bindReloadRoot(runtimeRoot);
        runtimeRoot.registerDomainCollector(stageDomainOwner);
        // The root owns trade collection and commits; the query binding reads the same state.
        VillagerTradeDomainOwner villagerTrades =
                new VillagerTradeDomainOwner();
        runtimeRoot.registerDomainCollector(villagerTrades);
        VillagerTradesFacade.install(villagerTrades.state());
        // Goal registration must run after STARTUP scripts have attached their listeners.
        GoalEvents.postRegister();
    }
}
