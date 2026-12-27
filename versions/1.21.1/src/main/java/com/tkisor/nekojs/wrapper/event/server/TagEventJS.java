package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.wrapper.registry.BuilderTags;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagLoader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TagEventJS {

    private static final String SOURCE = "NekoJS";

    private final ResourceLocation registryId;
    private final Map<ResourceLocation, List<TagLoader.EntryWithSource>> sourceMap;
    private final Map<ResourceLocation, List<TagLoader.EntryWithSource>> additions = new HashMap<>();
    private final Map<ResourceLocation, Set<ResourceLocation>> removals = new HashMap<>();
    private final Map<ResourceLocation, List<TagLoader.EntryWithSource>> replacements = new HashMap<>();

    public TagEventJS(ResourceLocation registryId, Map<ResourceLocation, List<TagLoader.EntryWithSource>> sourceMap) {
        this.registryId = registryId;
        this.sourceMap = sourceMap;
        // Reapply builder entries on every tag load before scripts make their changes.
        BuilderTags.flushInto(registryId, this::add);
    }

    public ResourceLocation getRegistry() {
        return registryId;
    }

    public void add(String tag, String entry) {
        add(ResourceLocation.parse(tag), ResourceLocation.parse(entry));
    }

    public void add(ResourceLocation tag, ResourceLocation entry) {
        additions.computeIfAbsent(tag, k -> new ArrayList<>())
                .add(new TagLoader.EntryWithSource(TagEntry.element(entry), SOURCE));
    }

    public void remove(String tag, String entry) {
        remove(ResourceLocation.parse(tag), ResourceLocation.parse(entry));
    }

    public void remove(ResourceLocation tag, ResourceLocation entry) {
        removals.computeIfAbsent(tag, k -> new HashSet<>()).add(entry);
    }

    /// Deletes the tag definition when applied. Additions in the same batch recreate it.
    /// A required reference to a missing tag can prevent the referring tag from loading.
    public void removeAll(String tag) {
        removeAll(ResourceLocation.parse(tag));
    }

    public void removeAll(ResourceLocation tag) {
        replacements.put(tag, new ArrayList<>());
    }

    /// Replaces the tag's entries. With no entries, this deletes the definition like [#removeAll(String)].
    public void replaceAll(String tag, String... entries) {
        replaceAll(ResourceLocation.parse(tag), entries);
    }

    public void replaceAll(ResourceLocation tag, String... entries) {
        List<TagLoader.EntryWithSource> list = new ArrayList<>();
        for (String entry : entries) {
            list.add(new TagLoader.EntryWithSource(TagEntry.element(ResourceLocation.parse(entry)), SOURCE));
        }
        replacements.put(tag, list);
    }

    public List<String> getEntries(String tag) {
        var entries = sourceMap.get(ResourceLocation.parse(tag));
        if (entries == null) return List.of();
        return entries.stream()
                .map(e -> e.entry().toString())
                .toList();
    }

    public void apply() {
        // Apply replacements first, then additions, then removals.
        for (var entry : replacements.entrySet()) {
            if (entry.getValue().isEmpty()) {
                sourceMap.remove(entry.getKey());
            } else {
                sourceMap.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
        }
        for (var entry : additions.entrySet()) {
            var list = sourceMap.computeIfAbsent(entry.getKey(), k -> new ArrayList<>());
            list.addAll(entry.getValue());
        }
        for (var entry : removals.entrySet()) {
            var list = sourceMap.get(entry.getKey());
            if (list == null) continue;
            // Remove required and optional elements, never same-named tag references.
            var ids = entry.getValue();
            list.removeIf(e -> {
                var target = e.entry();
                return !target.isTag() && ids.contains(target.getId());
            });
        }
    }
}
