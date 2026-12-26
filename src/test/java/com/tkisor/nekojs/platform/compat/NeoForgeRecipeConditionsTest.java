//? if neoforge && >=26 {
package com.tkisor.nekojs.platform.compat;

import com.google.gson.JsonObject;
import com.mojang.serialization.Lifecycle;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.neoforged.neoforge.common.conditions.ConditionalOps;
import net.neoforged.neoforge.common.conditions.ICondition;
import net.neoforged.neoforge.common.conditions.RegisteredCondition;
import net.neoforged.neoforge.common.conditions.TagEmptyCondition;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeoForgeRecipeConditionsTest {
    @Test
    void registeredResolvesEntriesThroughBothDirectAndReloadLookups() {
        var key = ResourceKey.<String>createRegistryKey(Identifier.parse("test:ingredients"));
        var registry = new MappedRegistry<>(key, Lifecycle.stable());
        var copper = Registry.registerForHolder(registry, Identifier.parse("test:copper"), "copper");
        registry.freeze();
        var pending = registry.prepareTagReload(new TagLoader.LoadResult<>(key, Map.of()));
        pending.apply();
        var present = new RegisteredCondition<>(copper.key());
        var missing = new RegisteredCondition<>(ResourceKey.create(key, Identifier.parse("test:missing")));
        for (var lookup : List.of(new RegistryAccess.ImmutableRegistryAccess(List.of(registry)),
                HolderLookup.Provider.create(Stream.of(pending.lookup())))) {
            var context = context(lookup);
            assertTrue(present.test(context));
            assertFalse(missing.test(context));
        }
    }

    @Test
    void tagEmptyUsesTheTagsBoundByEachReload() {
        var key = ResourceKey.<String>createRegistryKey(Identifier.parse("test:ingredients"));
        var registry = new MappedRegistry<>(key, Lifecycle.stable());
        var ingredient = Registry.registerForHolder(registry, Identifier.parse("test:copper"), "copper");
        var filled = TagKey.create(key, Identifier.parse("test:filled"));
        var empty = TagKey.create(key, Identifier.parse("test:empty"));
        var missing = TagKey.create(key, Identifier.parse("test:missing"));
        registry.freeze();

        var pending = registry.prepareTagReload(new TagLoader.LoadResult<>(key,
                Map.of(filled, List.of(ingredient), empty, List.of())));
        var registries = HolderLookup.Provider.create(Stream.of(pending.lookup()));
        pending.apply();
        var context = context(registries);
        assertTrue(context.isTagLoaded(filled));
        assertFalse(new TagEmptyCondition<>(filled).test(context));
        assertEquals(List.of(ingredient), context.getTag(filled));
        assertTrue(context.isTagLoaded(empty));
        assertTrue(new TagEmptyCondition<>(empty).test(context));
        assertFalse(context.isTagLoaded(missing));
        assertTrue(new TagEmptyCondition<>(missing).test(context));

        var next = registry.prepareTagReload(new TagLoader.LoadResult<>(key, Map.of(filled, List.of())));
        next.apply();
        var replay = context(HolderLookup.Provider.create(Stream.of(next.lookup())));
        assertTrue(new TagEmptyCondition<>(filled).test(replay));
        assertFalse(replay.isTagLoaded(empty));
    }

    private static ICondition.IContext context(HolderLookup.Provider registries) {
        // Read the same context as the conditional decoder without registering codecs globally in the test JVM.
        var ops = McRecipeConditions.createOps(registries);
        return ConditionalOps.retrieveContext().codec().parse(ops, new JsonObject()).getOrThrow();
    }
}
//?}
