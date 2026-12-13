package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.loot.LootTable;

/// Fabric payload for the versioned `ServerEvents.lootTableLoad` event. Scripts edit
/// the [LootTable.Builder] in place and cannot cancel this versioned notification.
/// NeoForge exposes a native event that allows table replacement and cancellation.
@Doc("Fired when a loot table is loaded (ServerEvents.lootTableLoad).")
@Doc("Modify via event.table (builder on fabric, full table on NeoForge).")
@Getter
public class LootTableLoadEventJS {

    @Doc("The loot table's id, e.g. 'minecraft:entities/zombie'.")
    private final Identifier id;

    @Doc("The table (builder on fabric, modify it in place).")
    private final LootTable.Builder table;

    @Doc("The registries access for building loot entries.")
    private final HolderLookup.Provider registries;

    public LootTableLoadEventJS(Identifier id, LootTable.Builder table,
                                HolderLookup.Provider registries) {
        this.id = id;
        this.table = table;
        this.registries = registries;
    }
}
