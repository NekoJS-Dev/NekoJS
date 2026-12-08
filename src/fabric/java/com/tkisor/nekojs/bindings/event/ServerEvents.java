// Fabric copy of the shared tree's ServerEvents interface, which is guarded file-wide by
// `//? if neoforge` (lifecycle, tick and similar buses pass straight through to the native
// NeoForge events). Fabric already has FabricServerEventBindings supplying a neutral subset under
// the same group name; this copy only adds the recipe-side buses and the villager trade
// declaration buses. Both use the group name SERVER_EVENTS, so EventGroupRegistry merges them
// into one ServerEvents group for scripts.
//
// Villager trades: the payloads use the same common classes from the shared tree (each bus has a
// single payload type across nodes, written the same way as ItemEvents.modification). Fabric wires
// the shared 26.x VillagerTradeDomainOwner so declarations preflight and commit against the
// server's reloadable VILLAGER_TRADE / TRADE_SET registries.
package com.tkisor.nekojs.bindings.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.recipe.StableRecipeEvent;
import com.tkisor.nekojs.core.villager.VillagerTradeDeclarationEventJS;
import com.tkisor.nekojs.core.villager.VillagerTradeReloadEventJS;
import com.tkisor.nekojs.stage.StableRecipeEventProjection;
import com.tkisor.nekojs.wrapper.DataGeneratorJS;
import com.tkisor.nekojs.wrapper.event.server.LootTableEventJS;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import com.tkisor.nekojs.wrapper.event.server.TagEventJS;
import net.minecraft.resources.Identifier;
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings;

/// Server script events (SERVER side): bus names match `ServerEvents` on NeoForge so scripts look
/// the same on both loaders.
public interface ServerEvents {
    static boolean hasStableLootTableLoadListeners() {
        return FabricServerEventBindings.LOOT_TABLE_LOAD.hasStableModuleListeners(ScriptType.SERVER);
    }

    EventGroup GROUP = EventGroup.of("ServerEvents");

    /// Dispatches tag events by registry id (for example `minecraft:item`).
    DispatchKey<TagEventJS, Identifier> TAG_REGISTRY_KEY = new DispatchKey<>() {
        @Override
        public Class<Identifier> keyType() {
            return Identifier.class;
        }

        @Override
        public Identifier eventToKey(TagEventJS event) {
            return event.getRegistry();
        }
    };

    /// Data generation stage key: scripts dispatch on it with
    /// `ServerEvents.generateData('after_mods', ...)`.
    DispatchKey<DataGeneratorJS, String> STAGE_KEY = new DispatchKey<>() {
        @Override
        public Class<String> keyType() {
            return String.class;
        }

        @Override
        public String eventToKey(DataGeneratorJS event) {
            return event.getStage();
        }
    };

    EventBusJS<RecipeEventJS, Void> RECIPES = GROUP.server("recipes", RecipeEventJS.class, api -> {
        api.versioned();
        api.stable().view(StableRecipeEvent.class, StableRecipeEventProjection::new)
                .scriptTypes(ScriptType.SERVER);
    });
    EventBusJS<RecipeEventJS, Void> AFTER_RECIPES = GROUP.server("afterRecipes", RecipeEventJS.class, api -> api.versioned());

    /// Data generation event: scripts write datapack JSON (loot tables, advancements, worldgen, and so on).
    @Doc("Data generation event for writing virtual datapack JSON (loot tables, advancements, worldgen, etc.). Dispatches by stage.")
    EventBusJS<DataGeneratorJS, String> GENERATE_DATA =
            GROUP.server("generateData", DataGeneratorJS.class, STAGE_KEY, api -> api.versioned());

    /// Fired during server data reload to create, modify, or remove loot tables at the JSON level.
    @Doc("Fired during reload to create, modify, or remove loot tables at the JSON level.")
    EventBusJS<LootTableEventJS, Void> LOOT_TABLES =
            GROUP.server("lootTables", LootTableEventJS.class, api -> api.versioned());

    /// Fired during reload to add or remove registry tag entries; dispatches by registry id.
    @Doc("Fired during reload to modify registry tags; dispatches by registry id (e.g. 'minecraft:item').")
    EventBusJS<TagEventJS, Identifier> TAGS =
            GROUP.server("tags", TagEventJS.class, TAG_REGISTRY_KEY, api -> api.versioned());

    /// Villager trade declarations collected during server startup and transactional reload.
    EventBusJS<VillagerTradeDeclarationEventJS, Void> TRADE_DECLARATION =
            GROUP.server("tradeDeclaration", VillagerTradeDeclarationEventJS.class, api -> api.versioned());

    /// Villager trade reload sub-event for inspecting committed trade counts and releasing obsolete sets.
    EventBusJS<VillagerTradeReloadEventJS, Void> TRADE_RELOAD =
            GROUP.server("tradeReload", VillagerTradeReloadEventJS.class, api -> api.versioned());
}
