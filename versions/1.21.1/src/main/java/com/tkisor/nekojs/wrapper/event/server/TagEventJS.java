package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.wrapper.registry.BuilderTags;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagLoader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class TagEventJS {

    private static final String SOURCE = "NekoJS";

    private final ResourceLocation registryId;
    private final Map<ResourceLocation, List<TagLoader.EntryWithSource>> sourceMap;
    private final Map<ResourceLocation, List<TagLoader.EntryWithSource>> additions = new HashMap<>();
    private final Map<ResourceLocation, List<TagLoader.EntryWithSource>> removals = new HashMap<>();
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
        removals.computeIfAbsent(tag, k -> new ArrayList<>())
                .add(new TagLoader.EntryWithSource(TagEntry.element(entry), SOURCE, true));
    }

    /** Removes every entry of the tag. Applied later, so it composes correctly with add/remove. */
    public void removeAll(String tag) {
        removeAll(ResourceLocation.parse(tag));
    }

    public void removeAll(ResourceLocation tag) {
        replacements.put(tag, new ArrayList<>());
    }

    /** Replaces the whole content of the tag with the given entries. */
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
            // Match by ID and tag status rather than TagEntry identity.
            var toRemove = entry.getValue().stream()
                    .map(TagLoader.EntryWithSource::entry)
                    .map(e -> new RemovalKey(e.getId(), e.isTag()))
                    .collect(Collectors.toSet());
            list.removeIf(e -> {
                var target = e.entry();
                return toRemove.contains(new RemovalKey(target.getId(), target.isTag()));
            });
        }
    }

    /// The required flag does not affect removal.
    private record RemovalKey(ResourceLocation id, boolean tag) {
    }
}
