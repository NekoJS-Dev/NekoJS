package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.stage.StageEvents;
import com.tkisor.nekojs.api.stage.StagePlayerRef;
import com.tkisor.nekojs.api.stage.StagesFacade;
import com.tkisor.nekojs.bindings.event.BlockEvents;
import com.tkisor.nekojs.core.JsonObjectAdapter;
import com.tkisor.nekojs.core.plugin.AdaptersPoint;
import com.tkisor.nekojs.core.plugin.EventsPoint;
import com.tkisor.nekojs.core.stage.NekoIdAdapter;
import com.tkisor.nekojs.core.stage.StageNotifyOptionsAdapter;
import com.tkisor.nekojs.core.stage.StagePlayerRefAdapter;
import com.tkisor.nekojs.core.stage.StagesBinding;
import com.tkisor.nekojs.fabric.event.FabricEntityEventBindings;
import com.tkisor.nekojs.fabric.event.FabricItemEventBindings;
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings;
import com.tkisor.nekojs.js.type_adapter.BlockAdapter;
import com.tkisor.nekojs.js.type_adapter.BlockEntityTypeAdapter;
import com.tkisor.nekojs.js.type_adapter.BlockPosAdapter;
import com.tkisor.nekojs.js.type_adapter.BlockStateAdapter;
import com.tkisor.nekojs.js.type_adapter.ComponentAdapter;
import com.tkisor.nekojs.js.type_adapter.CompoundTagAdapter;
import com.tkisor.nekojs.js.type_adapter.CreativeModeTabAdapter;
import com.tkisor.nekojs.js.type_adapter.EntityTypeAdapter;
import com.tkisor.nekojs.js.type_adapter.HolderAdapter;
import com.tkisor.nekojs.js.type_adapter.IdentifierAdapter;
import com.tkisor.nekojs.js.type_adapter.ItemAdapter;
import com.tkisor.nekojs.js.type_adapter.MobEffectAdapter;
import com.tkisor.nekojs.js.type_adapter.ParticleTypeAdapter;
import com.tkisor.nekojs.js.type_adapter.PotionAdapter;
import com.tkisor.nekojs.js.type_adapter.SoundEventAdapter;
import com.tkisor.nekojs.js.type_adapter.TagKeyAdapter;
import com.tkisor.nekojs.js.type_adapter.TypeAdapterDsl;
import com.tkisor.nekojs.js.type_adapter.Vec3Adapter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.component.Fireworks;

import java.util.List;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.event.ScriptEvents;
import com.tkisor.nekojs.api.facade.I18nFacade;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceRegister;
import com.tkisor.nekojs.bindings.RecipeSchemaBinding;
import com.tkisor.nekojs.bindings.event.CapabilityEvents;
import com.tkisor.nekojs.bindings.event.CommandEvents;
import com.tkisor.nekojs.bindings.event.EntityEvents;
import com.tkisor.nekojs.bindings.event.GoalEvents;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.bindings.event.LevelEvents;
import com.tkisor.nekojs.bindings.event.NetworkEvents;
import com.tkisor.nekojs.bindings.event.PlayerEvents;
import com.tkisor.nekojs.bindings.event.ServerEvents;
import com.tkisor.nekojs.bindings.event.client.KeyBindEvents;
import com.tkisor.nekojs.bindings.recipe.MinecraftRecipeHandler;
import com.tkisor.nekojs.bindings.static_access.BlockJS;
import com.tkisor.nekojs.bindings.static_access.CapabilitiesJS;
import com.tkisor.nekojs.bindings.static_access.ClientUiJS;
import com.tkisor.nekojs.bindings.static_access.ColorJS;
import com.tkisor.nekojs.bindings.static_access.DamageSourceJS;
import com.tkisor.nekojs.bindings.static_access.I18nJS;
import com.tkisor.nekojs.bindings.static_access.IngredientFactory;
import com.tkisor.nekojs.bindings.static_access.ItemJS;
import com.tkisor.nekojs.bindings.static_access.KMathJS;
import com.tkisor.nekojs.bindings.static_access.NativeBridgeJS;
import com.tkisor.nekojs.bindings.static_access.ParticleOptionsJS;
import com.tkisor.nekojs.bindings.static_access.StringUtilsJS;
import com.tkisor.nekojs.bindings.static_access.TestJS;
import com.tkisor.nekojs.bindings.static_access.TextIcons;
import com.tkisor.nekojs.bindings.static_access.TimeJS;
import com.tkisor.nekojs.bindings.static_access.UUIDJS;
import com.tkisor.nekojs.bindings.static_access.UtilsJS;
import com.tkisor.nekojs.core.plugin.BindingsPoint;
import com.tkisor.nekojs.core.plugin.ClientEventsPoint;
import com.tkisor.nekojs.fabric.event.FabricBlockEventBindings;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import com.tkisor.nekojs.fabric.event.FabricLevelEventBindingsV2;
import com.tkisor.nekojs.js.DelegatingBinding;
import com.tkisor.nekojs.js.type_adapter.IngredientAdapter;
import com.tkisor.nekojs.js.type_adapter.ItemStackAdapter;
import com.tkisor.nekojs.js.type_adapter.RecipeFilterAdapter;
import com.tkisor.nekojs.js.type_adapter.RecipeJsonValueAdapter;
import com.tkisor.nekojs.js.type_adapter.RegistryAutoAdapterScanner;
import com.tkisor.nekojs.wrapper.clientdata.ClientDataSyncJS;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import com.tkisor.nekojs.wrapper.network.NetworkJS;
import java.util.Set;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.TriState;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Fabric-side core plugin: registers the Fabric bridge event groups, core bindings, and
 * platform-independent type adapters.
 *
 * <p>Compared with {@code NekoJSCorePlugin} in the shared tree, each Fabric event group is
 * registered here and merged by group name in {@link EventGroupRegistry} while keeping neutral
 * payloads across loaders.
 *
 * <p>Adapters map dispatch string keys and script inputs onto registry and stage types; without
 * the matching adapter, dispatch or conversion reports an unsupported target type.
 */
@RegisterNekoJSPlugin(priority = NekoJSPlugin.CORE_PRIORITY)
public final class FabricCorePlugin implements NekoJSPlugin, EventsPoint.Contributor,
        ClientEventsPoint.Contributor,
        BindingsPoint.Contributor, AdaptersPoint.Contributor {

    static {
        StagePlayerRefAdapter.registerHostResolver(host -> {
            if (host instanceof Player player) {
                if (player.getClass().getName().contains("FakePlayer")) {
                    return StagePlayerRef.fake(player.getScoreboardName());
                }
                boolean client = player.level() != null && player.level().isClientSide();
                return client
                        ? StagePlayerRef.client(player.getStringUUID(), player.getScoreboardName())
                        : StagePlayerRef.of(player.getStringUUID(), player.getScoreboardName());
            }
            return null;
        });
    }

    @Override
    public void registerBinding(BindingRegistry registry) {
        registry.register(Binding.of("Native",
                new NativeBridgeJS()), expose -> expose.stable());
        registry.register(Binding.of("Item",
                new ItemJS()), expose -> expose.versioned());
        var stages = Binding.of("Stages",
                new StagesBinding(registry.scriptType()),
                StagesFacade.class);
        registry.register(stages);
        registry.register(stages, expose -> expose.stable());
        // Server-to-client key-value push (the read-only clientData side is registered by the common
        // built-in plugin)
        registry.register("Capabilities", new CapabilitiesJS());
        registry.register("ClientData", ClientDataSyncJS.class);
        // Recipe side: the Ingredient factory, the same-named vanilla class with its static members
        // delegated, and the RecipeSchema viewer binding
        registry.register(Binding.of("Ingredient",
                new DelegatingBinding(new IngredientFactory(),
                        Ingredient.class,
                        Set.of("of", "item", "tag", "any", "all", "not")),
                IngredientFactory.class));
        registry.register("RecipeSchema", new RecipeSchemaBinding());
        // Script-defined network channel (Network.sendToServer/sendToPlayer/sendToAll; the payload types
        // and the receivers are registered in FabricPlayNetwork)
        registry.register("Network", NetworkJS.class);
        // ---- Basic static bindings: plain vanilla or neutral helpers ----
        // Engine-side helpers (common/static_access)
        registry.register("Color", new ColorJS());
        registry.register("UUID", new UUIDJS());
        registry.register("StringUtils", new StringUtilsJS());
        registry.register("Time", new TimeJS());
        registry.register("Utils", new UtilsJS());
        // Math, icons, damage and particles
        registry.register("JavaMath", Math.class);
        registry.register("KMath", KMathJS.class);
        registry.register("TextIcons", TextIcons.class);
        registry.register(Binding.of("DamageSource",
                new DelegatingBinding(
                        new DamageSourceJS(),
                        DamageSource.class,
                        Set.of("of", "generic", "magic", "explosion", "drowning", "fall", "lava",
                                "lightning", "starvation", "outOfWorld")),
                DamageSourceJS.class));
        registry.register(Binding.of("ParticleOptions",
                new DelegatingBinding(
                        new ParticleOptionsJS(),
                        ParticleOptions.class,
                        Set.of("of")),
                ParticleOptionsJS.class));
        registry.register(ScriptType.TEST, "Test",
                new TestJS());
        // global/shared are not registered here: ScriptEnvironmentFactory installs a root-owned view per
        // generation (a private store per ScriptType plus an explicit shared entry)
        // Vanilla types and constant classes
        registry.register("ItemStack", ItemStack.class);
        registry.register("Items", Items.class);
        registry.register(Binding.of("Item",
                new DelegatingBinding(new ItemJS(),
                        Item.class,
                        Set.of("id", "idOf", "of", "empty")),
                ItemJS.class));
        registry.register(Binding.of("Block",
                new DelegatingBinding(new BlockJS(),
                        Block.class,
                        Set.of("id", "idOf")),
                BlockJS.class));
        registry.register("Blocks", Blocks.class);
        registry.register("BlockPos", BlockPos.class);
        registry.register("Direction", Direction.class);
        registry.register("Vec3", Vec3.class);
        registry.register("AABB", AABB.class);
        registry.register("MutableComponent", MutableComponent.class);
        registry.register("Component", Component.class);
        registry.register("DyeColor", DyeColor.class);
        registry.register("SoundEvents", SoundEvents.class);
        registry.register("ParticleTypes", ParticleTypes.class);
        registry.register("EntityType", EntityType.class);
        registry.register("CompoundTag", CompoundTag.class);
        registry.register("Identifier", Identifier.class);
        registry.register("MobEffects", MobEffects.class);
        registry.register("MobEffectInstance", MobEffectInstance.class);
        registry.register("DamageTypes", DamageTypes.class);
        registry.register("TriState", TriState.class);
        // Client class bindings (not registered on a dedicated server)
        if (registry.scriptType() == ScriptType.CLIENT) {
            var i18n = Binding.of("I18n", new I18nJS(),
                    I18nFacade.class);
            registry.register(i18n);
            registry.register(i18n, expose -> expose.stable());
            registry.register("ClientUI", new ClientUiJS());
            registry.register("Minecraft", Minecraft.class);
            registry.register("Screen", Screen.class);
            registry.register("Window", Window.class);
            registry.register("KeyMapping", KeyMapping.class);
            registry.register("InputConstants", InputConstants.class);
        }
    }

    @Override
    public void registerRecipeNamespaces(RecipeNamespaceRegister registry) {
        // minecraft namespace recipe types (shaped/shapeless/smelting and related handlers)
        registry.register(new RecipeNamespaceEntry("minecraft",
                e -> new MinecraftRecipeHandler(
                        (RecipeEventJS) e),
                MinecraftRecipeHandler.class));
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        // Ensure Fabric block and level v2 event bindings initialize their EventHandler fields on
        // BlockEvents.GROUP and LevelEvents.GROUP even when registerEvents runs standalone in tests or catalogs.
        FabricBlockEventBindings.bootstrap();
        FabricLevelEventBindingsV2.bootstrap();
        // broken / rightClicked / leftClicked / block v2: FabricBlockEventBindings hooks PlayerBlockBreakEvents.BEFORE and bootstraps v2
        registry.register(BlockEvents.GROUP);
        // Declaration side of custom script events (ScriptEvents.server/client from STARTUP, platform
        // independent)
        registry.register(ScriptEvents.GROUP);
        // Built-in portable StageEvents group (server customize/gates/added/removed/expired and clientAdded/clientRemoved)
        registry.register(StageEvents.GROUP);
        // Server lifecycle, tick, player join/leave and chat: the neutral payload subset
        registry.register(FabricServerEventBindings.SERVER_EVENTS);
        registry.register(FabricServerEventBindings.PLAYER_EVENTS);
        // Recipe scripts (recipes/afterRecipes): the bus is declared on the node's twin ServerEvents and
        // fired by the RecipeManagerMixin twin; merging puts the same-named "ServerEvents" group in the
        // same group as the lifecycle bus above
        registry.register(ServerEvents.GROUP);
        // AI goal registration (STARTUP): the consumer FabricEntityEventBindings.postJoinLevel is running,
        // and NekoJSFabricMod.initializeScripts calls postRegister after the STARTUP scripts load
        registry.register(CapabilityEvents.GROUP);
        registry.register(GoalEvents.GROUP);
        // Entity joinLevel / death / damagePre / damagePost (dispatched by entity type)
        registry.register(FabricEntityEventBindings.ENTITY_EVENTS);
        // Item rightClicked (dispatched by item id)
        registry.register(FabricItemEventBindings.ITEM_EVENTS);
        // Script-defined network channel: the server/client buses dispatch by channel (the receivers live in
        // FabricPlayNetwork, the send side is NetworkJS to PlayPacketDispatchers)
        registry.register(NetworkEvents.GROUP);
        // Dimension loaded/unloaded/tickPre/tickPost and v2 save/explosion events (FabricLevelEventBindings + V2, neutral payloads)
        registry.register(LevelEvents.GROUP);
        // Command registration (FabricCommandEventBindings: scripts register commands on event.dispatcher)
        registry.register(CommandEvents.GROUP);
        // Item tooltip (client; FabricClientEventBindings hooks ItemTooltipCallback; the group name
        // "ItemEvents" merges with the rightClicked group from FabricItemEventBindings)
        registry.register(ItemEvents.GROUP);
        // Mixin-side player event subset (container open/close, crafting, smelting, break, advancement,
        // entity interaction, dimension change; neutral payloads; merges with the same-named
        // FabricServerEventBindings.PLAYER_EVENTS)
        registry.register(PlayerEvents.GROUP);
        // Mixin-side entity event subset (drops/finalizeSpawn/tickPre/tickPost/leaveLevel; merges with the
        // same-named FabricEntityEventBindings.ENTITY_EVENTS)
        registry.register(EntityEvents.GROUP);
    }

    @Override
    public void registerClientEvents(EventGroupRegistry registry) {
        // Client events (CLIENT scripts are loaded by NekoJSFabricClient before initial Options and resource reload)
        registry.register(FabricClientEventBindings.CLIENT_EVENTS);
        // Script key bindings (register/pressed/released/tick; twin KeyBindEvents, polled by
        // NekoJSFabricClient)
        registry.register(KeyBindEvents.GROUP);
    }

    @Override
    public void registerAdapters(JSTypeAdapterRegistry registry) {
        registry.register(new IdentifierAdapter());
        registry.register(new NekoIdAdapter());
        registry.register(new StagePlayerRefAdapter());
        registry.register(new StageNotifyOptionsAdapter());
        registry.register(new HolderAdapter());
        registry.register(new ComponentAdapter());
        registry.register(new EntityTypeAdapter());
        registry.register(new BlockAdapter());
        registry.register(new BlockStateAdapter());
        registry.register(new BlockPosAdapter());
        registry.register(new Vec3Adapter());
        registry.register(new CompoundTagAdapter());
        registry.register(new TagKeyAdapter());
        registry.register(new ItemAdapter());
        // alias: ItemLike parameters reuse the Item adapter input shape (id strings and so on); the value is
        // converted to an Item first and then adapted through asItem
        registry.registerAlias(ItemLike.class,
                Item.class, Item::asItem);
        registry.register(new MobEffectAdapter());
        registry.register(new PotionAdapter());
        registry.register(new SoundEventAdapter());
        registry.register(new ParticleTypeAdapter());
        registry.register(new BlockEntityTypeAdapter());
        registry.register(new CreativeModeTabAdapter());
        // Recipe-side: ItemStack/Ingredient/Filter/Recipe JSON values
        registry.register(new ItemStackAdapter());
        registry.register(new IngredientAdapter());
        registry.register(new RecipeFilterAdapter());
        registry.register(new RecipeJsonValueAdapter());
        registry.register(new JsonObjectAdapter());
        // Codec fallback adapter (precedence=LOWEST): arbitrary JS value -> JsonElement -> codec.parse(JsonOps)
        TypeAdapterDsl.registerCodec(registry, Fireworks.class, Fireworks.CODEC);
        // Automatic registry adapter fallback: dynamically adds string ID conversion for vanilla registry types
        // without manual adapters across both BuiltInRegistries and Registries holders.
        RegistryAutoAdapterScanner.installInto(
                registry, List.of(BuiltInRegistries.class, Registries.class));
    }
}
