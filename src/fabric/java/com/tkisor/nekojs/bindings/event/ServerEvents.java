// Fabric copy of the shared tree's ServerEvents interface, which is guarded file-wide by
// `//? if neoforge` (lifecycle, tick and similar buses pass straight through to the native
// NeoForge events). Fabric already has FabricServerEventBindings supplying a neutral subset under
// the same group name; this copy only adds the recipe-side buses and the villager trade
// declaration buses. Both use the group name SERVER_EVENTS, so EventGroupRegistry merges them
// into one ServerEvents group for scripts.
//
// Villager trades: the payloads use the same common classes from the shared tree (each bus has a
// single payload type across nodes, written the same way as ItemEvents.modification). Fabric has
// no adapter that mutates the trade registry, so it wires VillagerTradeUnavailableDomainOwner:
// declarations are still collected, and the whole batch is rejected during preflight with an
// explicit unavailable reason (the reload reports a structured failure and the previous active
// set is kept), rather than being silently ignored.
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
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import com.tkisor.nekojs.wrapper.event.server.TagEventJS;
import net.minecraft.resources.Identifier;

/** Recipe script events (SERVER side): the bus names match {@code ServerEvents} on NeoForge, so
 * scripts look the same on both loaders. */
public interface ServerEvents {
    static boolean hasStableLootTableLoadListeners() {
        return com.tkisor.nekojs.fabric.event.FabricServerEventBindings.LOOT_TABLE_LOAD.hasStableModuleListeners(ScriptType.SERVER);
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

    EventBusJS<RecipeEventJS, Void> RECIPES = GROUP.server("recipes", RecipeEventJS.class, api -> {
        api.versioned();
        api.stable().view(StableRecipeEvent.class, StableRecipeEventProjection::new)
                .scriptTypes(ScriptType.SERVER);
    });
    EventBusJS<RecipeEventJS, Void> AFTER_RECIPES = GROUP.server("afterRecipes", RecipeEventJS.class, api -> api.versioned());

    /// Fired during reload to add or remove registry tag entries; dispatches by registry id.
    @Doc("Fired during reload to modify registry tags; dispatches by registry id (e.g. 'minecraft:item').")
    EventBusJS<TagEventJS, Identifier> TAGS =
            GROUP.server("tags", TagEventJS.class, TAG_REGISTRY_KEY, api -> api.versioned());

    /** Villager trade declarations: see the file header; on Fabric the whole batch is explicitly
     * unavailable. */
    EventBusJS<VillagerTradeDeclarationEventJS, Void> TRADE_DECLARATION =
            GROUP.server("tradeDeclaration", VillagerTradeDeclarationEventJS.class, api -> api.versioned());

    /** Villager trade reload sub-event: same as above. */
    EventBusJS<VillagerTradeReloadEventJS, Void> TRADE_RELOAD =
            GROUP.server("tradeReload", VillagerTradeReloadEventJS.class, api -> api.versioned());
}
