// 1.21.1 override of the 26.x client entry point in src/main.
package com.tkisor.nekojs.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.bindings.event.client.ClientEvents;
import com.tkisor.nekojs.client.renderer.NekoEntityRenderers;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.plugin.PluginGenerationHooks;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.wrapper.DataGeneratorJS;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataStore;
import com.tkisor.nekojs.wrapper.registry.gen.EntityTypeBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.fml.event.lifecycle.FMLConstructModEvent;
import com.tkisor.nekojs.wrapper.pdata.PDataSyncService;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.common.NeoForge;
import java.nio.file.Path;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import com.google.gson.JsonObject;
import com.tkisor.nekojs.client.gui.ErrorDashboardScreens;
import com.tkisor.nekojs.client.posteffect.PostEffectDomainOwner;
import com.tkisor.nekojs.platform.compat.McClientCompat;
import com.tkisor.nekojs.resource.NekoJSPackLoader;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import net.minecraft.server.packs.PackType;

/** Client-side initialization and NeoForge event wiring for NekoJS on 1.21.1. */
public class NekoJSClient {

    /** Registers client commands, lifecycle hooks, reload listeners, and entity renderers. */
    public static void register(IEventBus modEventBus, NekoRuntimeRoot root) {
        ErrorDashboardScreens.install(
                () -> root.openBuiltinUiSession(McClientCompat.get()::scheduleClientTask),
                McClientCompat.get());
        NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent event) ->
                event.getDispatcher().register(Commands.literal("nekojs")
                        .then(Commands.literal("browse").executes(context -> BrowseCommand.open()))));
        modEventBus.addListener((FMLConstructModEvent event) -> onClientSetup(event, root));
        modEventBus.addListener((RegisterClientReloadListenersEvent event) -> onClientResourceReload(event, root));
        modEventBus.addListener(NekoJSClient::onRegisterEntityRenderers);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> onClientTickPost(event, root));
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> onClientLoggingIn(event, root));
        NeoForge.EVENT_BUS.addListener(NekoJSClient::onLevelUnload);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            ClientStageMirror.SHARED.clear();
            StageWireProtocol.clearCachedSummary(ClientStageMirror.SHARED);
            LegacyStageNotificationClient.clear();
        });
        ClientEvents.bindModBus(modEventBus);
    }

    /// Some events need a very early hook point, such as RegisterKeyMappingsEvent.
    static void onClientSetup(FMLConstructModEvent event, NekoRuntimeRoot root) {
        event.enqueueWork(() -> {
            NekoJS.LOGGER.debug("Client environment ready, loading CLIENT scripts...");
            root.load(ScriptType.CLIENT);
            ScriptTypeEnv.logger(ScriptType.CLIENT).debug("Early script injection...");
            // Initial loading uses active listeners. Apply post-effects as a batch only after preflight;
            // later resource reloads collect the plan as part of the reload transaction.
            PostEffectDomainOwner postEffects = postEffectDomain(root);
            if (postEffects != null) {
                postEffects.applyInitialPlan();
            }
        });
    }

    /// Returns the post-effect declaration domain owner (a domain collector authorized by root), or
    /// `null` when none is registered, in which case the collection point is skipped.
    private static PostEffectDomainOwner postEffectDomain(NekoRuntimeRoot root) {
        var collector = root == null ? null : root.domainCollector(PostEffectDomainOwner.DOMAIN);
        return collector instanceof PostEffectDomainOwner owner ? owner : null;
    }

    private static void onRegisterEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        EntityTypeBuilder.registeredEntityTypes().forEach(type -> event.registerEntityRenderer(type,
                NekoEntityRenderers.provider(EntityTypeBuilder.renderConfiguration(type))));
    }

    private static void onClientLoggingIn(ClientPlayerNetworkEvent.LoggingIn event, NekoRuntimeRoot root) {
        var player = event.getPlayer();
        if (player != null) {
            ClientStageMirror.SHARED.setLocalPlayer(player.getStringUUID(), player.getScoreboardName());
        }
        // Login runs on the client thread after the integrated server publishes WORLD sources.
        // Remote sources already activate during configuration; do not reload them again here.
        if (!event.getConnection().isMemoryConnection() || ScriptPackRegistry.get().worldPacks().isEmpty()) {
            return;
        }
        try {
            root.reload(ScriptType.CLIENT);
        } catch (Exception failure) {
            NekoJS.LOGGER.error("[NEKO-1017] CLIENT reload after local world pack activation failed", failure);
            root.errorTracker().recordCallbackError(ScriptType.CLIENT, "world_pack_login", failure);
        }
    }

    private static void onClientTickPost(ClientTickEvent.Post event, NekoRuntimeRoot root) {
        var player = Minecraft.getInstance().player;
        if (player != null) {
            ClientStageMirror.SHARED.setLocalPlayer(player.getStringUUID(), player.getScoreboardName());
        }
        ClientStageMirror.SHARED.tickClient();
        root.flushReadyNodeTimers(ScriptType.CLIENT);
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            PDataSyncService.clearClientMirrors();
            // Server-pushed values belong to the current world.
            ClientDataStore.SHARED.clear();
        }
    }

    private static void onClientResourceReload(RegisterClientReloadListenersEvent event, NekoRuntimeRoot root) {
        // On 1.21.1 the reload listener needs no explicit ID.
        event.registerReloadListener((ResourceManagerReloadListener) resourceManager -> {
            LegacyStageNotificationClient.invalidateTextures();
            NekoJS.LOGGER.debug("Detected client resource reload (F3 + T), reloading CLIENT scripts...");
            try {
                root.reload(ScriptType.CLIENT);
            } catch (Exception e) {
                // Report reload failures in the client error panel as well as the log.
                NekoJS.LOGGER.error("CLIENT script reload (F3+T) failed", e);
                root.errorTracker().recordCallbackError(ScriptType.CLIENT, "client_reload", e);
            }
            postClientGeneration(root);
        });
    }

    /// Generates assets and fallback models before writing language files to the client resource pack.
    private static void postClientGeneration(NekoRuntimeRoot root) {
        try {
            Path assets = NekoJSPaths.get().assets();
            DataGeneratorJS generator = new DataGeneratorJS(assets, "after_mods");
            NekoJSPackLoader.prepareItemAssets(PackType.CLIENT_RESOURCES);
            PluginGenerationHooks.fireGenerateAssets(generator);
            ClientEvents.GENERATE_ASSETS.post(generator, "after_mods");
            // Fill in default template models for registered spawn eggs that did not provide a custom item model.
            generateSpawnEggModels(generator);
            // Validate all plugin and listener language codes before writing the first language file.
            var langs = PluginGenerationHooks.resolveGeneratedLangs(ClientEvents.LANG.registeredKeys());
            for (String lang : langs) {
                LangGeneratorJS langGenerator = new LangGeneratorJS(lang);
                PluginGenerationHooks.fireGenerateLang(langGenerator);
                ClientEvents.LANG.post(langGenerator, lang);
                langGenerator.writeTo(assets, lang);
            }
        } catch (Exception e) {
            NekoJS.LOGGER.error("Client asset generation failed", e);
            root.errorTracker().recordCallbackError(ScriptType.CLIENT, "generate_assets", e);
        }
    }
    private static void generateSpawnEggModels(DataGeneratorJS generator) {
        for (ResourceLocation id : EntityTypeBuilder.registeredSpawnEggs()) {
            String modelPath = id.getNamespace() + "/models/item/" + id.getPath() + ".json";
            if (generator.getJson(modelPath) != null) {
                continue;
            }
            JsonObject model = new JsonObject();
            model.addProperty("parent", "minecraft:item/template_spawn_egg");
            generator.json(modelPath, model);
        }
    }
}
