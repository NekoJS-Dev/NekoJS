//? if neoforge {
package com.tkisor.nekojs.bindings.static_access;

//? if >=26.3 {
/*import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Compostable;
import net.minecraft.world.item.component.CookingFuel;
import net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProvider;
import net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProviders;
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt;
import java.util.Map;
*///?} else {
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.datamaps.builtin.Compostable;
import net.neoforged.neoforge.registries.datamaps.builtin.FurnaceFuel;
import net.neoforged.neoforge.registries.datamaps.builtin.NeoForgeDataMaps;
//?}

/// Read-only NeoForge queries for fuel and compost values. Missing data and
/// script inputs of `null` or `undefined` return `null`, so scripts can use `??`
/// for defaults. Query other data maps with `Registry.get(...).dataMapValue(...)`.
public class DataMapJS {

//? if >=26.3 {
/*    private static final Map<ResourceKey<ContextIntProvider>, Integer> VANILLA_BURN_TIMES = Map.ofEntries(
            Map.entry(ContextIntProviders.COOKING_TIME_BAMBOO, 50),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOL_SLABS, 50),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOL_CARPETS, 67),
            Map.entry(ContextIntProviders.COOKING_TIME_DRY_PLANTS, 100),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOD_ITEMS_EXTRA_SMALL, 100),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOL, 100),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOD_SLABS, 150),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOD_ITEMS_LARGE, 200),
            Map.entry(ContextIntProviders.COOKING_TIME_ROOTS, 300),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOD_BLOCKS, 300),
            Map.entry(ContextIntProviders.COOKING_TIME_WOOD_ITEMS_SMALL, 300),
            Map.entry(ContextIntProviders.COOKING_TIME_HANGING_SIGNS, 800),
            Map.entry(ContextIntProviders.COOKING_TIME_BOATS, 1200),
            Map.entry(ContextIntProviders.COOKING_TIME_COAL, 1600),
            Map.entry(ContextIntProviders.COOKING_TIME_BLAZE_ROD, 2400),
            Map.entry(ContextIntProviders.COOKING_TIME_DRIED_KELP_BLOCK, 4001),
            Map.entry(ContextIntProviders.COOKING_TIME_COAL_BLOCK, 16000),
            Map.entry(ContextIntProviders.COOKING_TIME_LAVA_BUCKET, 20000)
    );

    private static final Map<ResourceKey<ContextIntProvider>, Float> VANILLA_COMPOST_CHANCES = Map.of(
            ContextIntProviders.COMPOSTABLE_LOW, 0.3f,
            ContextIntProviders.COMPOSTABLE_LOW_MEDIUM, 0.5f,
            ContextIntProviders.COMPOSTABLE_MEDIUM, 0.65f,
            ContextIntProviders.COMPOSTABLE_MEDIUM_HIGH, 0.85f,
            ContextIntProviders.COMPOSTABLE_ALWAYS_ADD_ONE, 1.0f
    );

    /// Burn time in ticks of this item as furnace fuel; returns `null` when it is not a fuel.
    public Integer furnaceFuel(ItemStack stack) {
        if (stack == null) {
            throw new IllegalArgumentException("DataMap.furnaceFuel: stack must not be null");
        }
        CookingFuel fuel = stack.get(DataComponents.COOKING_FUEL);
        if (fuel == null) {
            return null;
        }
        ResolvableInt burnTime = fuel.burnTime();
        if (burnTime instanceof ResolvableInt.Constant constant) {
            return constant.value();
        }
        if (burnTime instanceof ResolvableInt.Reference reference) {
            return VANILLA_BURN_TIMES.get(reference.key());
        }
        return null;
    }

    /// Compost chance of this item (0.0 ~ 1.0); returns `null` when it is not compostable.
    public Float compostable(ItemStack stack) {
        if (stack == null) {
            throw new IllegalArgumentException("DataMap.compostable: stack must not be null");
        }
        Compostable compostable = stack.get(DataComponents.COMPOSTABLE);
        if (compostable == null) {
            return null;
        }
        ResolvableInt layers = compostable.layers();
        if (layers instanceof ResolvableInt.Constant constant) {
            return constant.value() > 0 ? 1.0f : 0.0f;
        }
        if (layers instanceof ResolvableInt.Reference reference) {
            return VANILLA_COMPOST_CHANCES.get(reference.key());
        }
        return null;
    }
*///?} else {
    /// Returns burn time in ticks, or `null` if the item is not fuel.
    ///
    /// @see #itemHolder(ItemStack, String)
    public Integer furnaceFuel(ItemStack stack) {
        FurnaceFuel fuel = itemHolder(stack, "furnaceFuel").getData(NeoForgeDataMaps.FURNACE_FUELS);
        return fuel == null ? null : fuel.burnTime();
    }

    /** Compost chance of this item (0.0 ~ 1.0); returns {@code null} when it is not compostable. */
    public Float compostable(ItemStack stack) {
        Compostable compostable = itemHolder(stack, "compostable").getData(NeoForgeDataMaps.COMPOSTABLES);
        return compostable == null ? null : compostable.chance();
    }

    /// Resolves the holder for [NeoForgeDataMaps] queries. Direct Java callers
    /// must pass a non-null stack; script nulls arrive as `ItemStack.EMPTY`.
    private static Holder<Item> itemHolder(ItemStack stack, String entry) {
        if (stack == null) {
            throw new IllegalArgumentException("DataMap." + entry + ": stack must not be null");
        }
        return BuiltInRegistries.ITEM.wrapAsHolder(stack.getItem());
    }
//?}
}
//?}
