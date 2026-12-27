package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.wrapper.registry.BuilderTags;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.tags.TagEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Each `ServerEvents.tags` instance collects changes for one registry and applies them
/// to the loader map in one `apply()` call. A later addition can extend a replacement.
/// A new event over the same map sees the previously applied entries.
class TagEventJSApplyContractTest {

    @BeforeEach
    @AfterEach
    void clearPendingBuilderTags() {
        BuilderTags.clear();
    }

    private static Identifier id(String text) {
        return Identifier.parse(text);
    }

    private static Map<Identifier, List<TagLoader.EntryWithSource>> sourceMap() {
        Map<Identifier, List<TagLoader.EntryWithSource>> map = new HashMap<>();
        List<TagLoader.EntryWithSource> entries = new ArrayList<>();
        entries.add(new TagLoader.EntryWithSource(
                TagEntry.element(id("minecraft:stone")), "minecraft"));
        entries.add(new TagLoader.EntryWithSource(
                TagEntry.element(id("minecraft:dirt")), "minecraft"));
        map.put(id("nekojs:existing"), entries);
        return map;
    }

    private static List<String> entryIds(Map<Identifier, List<TagLoader.EntryWithSource>> map, String tag) {
        List<String> ids = new ArrayList<>();
        for (TagLoader.EntryWithSource entry : map.get(id(tag))) {
            ids.add(entry.entry().id.toString());
        }
        return ids;
    }

    @Test
    void addAppendsAndRemoveDeletesByIdIgnoringSource() {
        Map<Identifier, List<TagLoader.EntryWithSource>> sourceMap = sourceMap();
        TagEventJS event = new TagEventJS(id("minecraft:item"), sourceMap);

        event.add("nekojs:existing", "nekojs:added");
        event.remove("nekojs:existing", "minecraft:stone");
        event.apply();

        assertEquals(List.of("minecraft:dirt", "nekojs:added"), entryIds(sourceMap, "nekojs:existing"),
                "remove deletes the matching source entry (source label ignored); add appends after it");
    }

    @Test
    void removalWinsOverLaterAdditionsButLeavesSameNamedTagReferencesIntact() {
        var map = sourceMap();
        var tag = id("nekojs:existing");
        var stone = id("minecraft:stone");
        var reference = new TagLoader.EntryWithSource(TagEntry.tag(stone), "test");
        map.put(tag, new ArrayList<>(List.of(
                new TagLoader.EntryWithSource(TagEntry.element(stone), "vanilla"),
                new TagLoader.EntryWithSource(TagEntry.optionalElement(stone), "other"),
                reference)));
        var event = new TagEventJS(id("minecraft:item"), map);
        event.remove(tag, stone);
        event.add(tag, stone);
        event.apply();
        assertEquals(List.of(reference), map.get(tag));
        assertTrue(map.get(tag).getFirst().entry().tag);
    }

    @Test
    void addCreatesTagsThatDidNotExistAndRemoveAllDeletesWholeTags() {
        Map<Identifier, List<TagLoader.EntryWithSource>> sourceMap = sourceMap();
        TagEventJS event = new TagEventJS(id("minecraft:item"), sourceMap);

        event.add("nekojs:brand_new", "minecraft:stone");
        event.apply();
        assertEquals(List.of("minecraft:stone"), entryIds(sourceMap, "nekojs:brand_new"),
                "adding to an unknown tag creates it in the loader map");

        TagEventJS second = new TagEventJS(id("minecraft:item"), sourceMap);
        second.removeAll("nekojs:brand_new");
        second.apply();
        assertFalse(sourceMap.containsKey(id("nekojs:brand_new")),
                "removeAll deletes the tag from the loader map (deferred to apply)");
    }

    @Test
    void emptyReplacementDeletesTheDefinitionAndAdditionsCanRecreateIt() {
        var map = sourceMap();
        var event = new TagEventJS(id("minecraft:item"), map);
        event.replaceAll("nekojs:existing");
        event.apply();
        assertFalse(map.containsKey(id("nekojs:existing")));

        var next = new TagEventJS(id("minecraft:item"), map);
        next.removeAll("nekojs:existing");
        next.add("nekojs:existing", "minecraft:coal");
        next.apply();
        assertEquals(List.of("minecraft:coal"), entryIds(map, "nekojs:existing"));
    }

    @Test
    void replaceAllWinsOverPriorContentButLaterAddsStillAppend() {
        Map<Identifier, List<TagLoader.EntryWithSource>> sourceMap = sourceMap();
        TagEventJS event = new TagEventJS(id("minecraft:item"), sourceMap);

        event.replaceAll("nekojs:existing", "minecraft:oak_log", "minecraft:birch_log");
        event.add("nekojs:existing", "nekojs:extra");
        event.apply();

        assertEquals(List.of("minecraft:oak_log", "minecraft:birch_log", "nekojs:extra"),
                entryIds(sourceMap, "nekojs:existing"),
                "replaceAll replaces the whole tag content; additions declared afterwards still append");
    }

    @Test
    void reloadInstancesRestartDeclarationFromTheAppliedSourceState() {
        Map<Identifier, List<TagLoader.EntryWithSource>> sourceMap = sourceMap();
        TagEventJS first = new TagEventJS(id("minecraft:item"), sourceMap);
        first.add("nekojs:existing", "nekojs:first_pass");
        first.apply();

        // The next (re)load constructs a fresh event over the post-apply map: undeclared
        // modifications do not reappear, and the observed entries include the applied ones.
        TagEventJS second = new TagEventJS(id("minecraft:item"), sourceMap);
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "nekojs:first_pass"),
                second.getEntries("nekojs:existing"),
                "the reload pass observes exactly the previously applied state");
        second.add("nekojs:existing", "nekojs:second_pass");
        second.apply();
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "nekojs:first_pass", "nekojs:second_pass"),
                entryIds(sourceMap, "nekojs:existing"),
                "each load re-asserts its own declarations on top of the applied state");
    }

    @Test
    void getEntriesReadsTheCurrentSourceWithoutMutation() {
        Map<Identifier, List<TagLoader.EntryWithSource>> sourceMap = sourceMap();
        TagEventJS event = new TagEventJS(id("minecraft:item"), sourceMap);

        assertEquals(List.of("minecraft:stone", "minecraft:dirt"), event.getEntries("nekojs:existing"));
        assertEquals(List.of(), event.getEntries("nekojs:unknown"));
        assertEquals(List.of("minecraft:stone", "minecraft:dirt"), event.getEntries("nekojs:existing"),
                "querying does not mutate the source map");
    }
}
