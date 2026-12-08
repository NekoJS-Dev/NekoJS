package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.client.BrowseCommand;
import com.tkisor.nekojs.client.posteffect.PostEffectDomainOwner;
import com.tkisor.nekojs.client.render.ClientRenderDomainOwner;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.fabric.client.FabricClientRenderEvents;
import com.tkisor.nekojs.fabric.client.FabricClientResourceReload;
import com.tkisor.nekojs.fabric.resource.FabricDirectoryPackSource;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import com.tkisor.nekojs.client.renderer.NekoEntityRenderers;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import com.tkisor.nekojs.wrapper.registry.gen.EntityTypeBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.renderer.entity.EntityRenderers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.tkisor.nekojs.bindings.event.client.KeyBindEvents;
import com.tkisor.nekojs.client.gui.ErrorDashboardScreens;
import com.tkisor.nekojs.fabric.resource.FabricClientPackResources;
import com.tkisor.nekojs.platform.compat.McClientCompat;

/// Fabric client entry: wires client event bridges, registers client domain collectors, and hooks
/// `CLIENT` script loading and asset/language generation into client startup and F3+T reloads.
///
/// On Fabric, `MixinClientRegistration#nekojs$loadBeforeOptions` loads `CLIENT` scripts before
/// initial `Options` construction and before `PackRepository.openAllSelected()` invokes
/// `FabricDirectoryPackSource.openFull`. That guarantees initial `ClientEvents.generateAssets` and
/// `ClientEvents.lang` listeners are already registered before the first client resource reload,
/// and subsequent F3+T reloads re-run `CLIENT` scripts and regeneration through the same `openFull`
/// hook without any additional Mixin.
public final class NekoJSFabricClient implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("NekoJS-Fabric");

    @Override
    public void onInitializeClient() {
        ErrorDashboardScreens.install(
                () -> {
                    var root = NekoJSFabricMod.runtimeRootOrNull();
                    if (root == null) {
                        throw new IllegalStateException("[NEKO-7015] Fabric runtime root is not assembled");
                    }
                    return root.openBuiltinUiSession(
                            McClientCompat.get()::scheduleClientTask);
                },
                McClientCompat.get());
        // Keep the local utility off /nekojs so it cannot shadow the server command tree.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("nekojs-browse")
                        .executes(context -> BrowseCommand.open())));
        LOGGER.info("NekoJS fabric client entrypoint reached.");
        registerScriptEntityRenderers();
        var clientResourceReload = new FabricClientResourceReload(NekoJSFabricMod::runtimeRootOrNull);
        FabricDirectoryPackSource.setClientOpenFullHook(clientResourceReload::onOpenFull);
        Runnable refreshPackResources = FabricClientPackResources.register(
                NekoJSFabricMod::runtimeRootOrNull,
                clientResourceReload::runWithoutScriptReload);
        FabricPackSync.registerClient(refreshPackResources);
        FabricPlayNetwork.registerClient();
        FabricPDataSync.registerClient();
        // Script key bindings: the register entry plus pressed/released/tick polling through
        // ClientTickEvents.
        KeyBindEvents.register();
        var initialRoot = NekoJSFabricMod.runtimeRootOrNull();
        if (initialRoot != null) {
            registerClientDomainCollectors(initialRoot);
        }
        FabricClientRenderEvents.register();
        FabricClientEventBindings.register(() -> {
            // The root comes from the loader entry's package-private accessor, because the loader
            // instantiates the fabric entrypoint reflectively and cannot inject it.
            var root = NekoJSFabricMod.runtimeRootOrNull();
            if (root == null) {
                throw new IllegalStateException("[NEKO-1017] Fabric CLIENT runtime root is not assembled");
            }
            loadClientScriptsAndApplyInitialDomains(root);
            clientResourceReload.markInitialScriptsLoaded();
        });
        LOGGER.info("NekoJS Fabric client bindings registered.");
    }

    /// Registers client-only transactional domain collectors on the runtime root before initial
    /// CLIENT script loading.
    static void registerClientDomainCollectors(NekoRuntimeRoot root) {
        if (root.domainCollector(PostEffectDomainOwner.DOMAIN) == null) {
            root.registerDomainCollector(new PostEffectDomainOwner(FabricClientEventBindings.POST_EFFECTS));
        }
        if (root.domainCollector(ClientRenderDomainOwner.DOMAIN) == null) {
            root.registerDomainCollector(new ClientRenderDomainOwner());
        }
    }

    /// Loads CLIENT scripts and triggers the initial post-effect declaration batch collection,
    /// mirroring `NekoJSClient#onClientSetup` on NeoForge.
    static void loadClientScriptsAndApplyInitialDomains(NekoRuntimeRoot root) {
        root.load(ScriptType.CLIENT);
        var collector = root.domainCollector(PostEffectDomainOwner.DOMAIN);
        if (collector instanceof PostEffectDomainOwner postEffects) {
            postEffects.applyInitialPlan();
        }
    }

    /** Registers the configured visible renderer for every startup entity type. */
    @SuppressWarnings("deprecation")
    private static void registerScriptEntityRenderers() {
        EntityTypeBuilder.registeredEntityTypes().forEach(type ->
                EntityRenderers.register(type, NekoEntityRenderers.provider(EntityTypeBuilder.renderConfiguration(type))));
    }
}
