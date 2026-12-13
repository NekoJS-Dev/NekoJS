package com.tkisor.nekojs.wrapper.registry;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

import java.util.List;

/// {@link #tag(String...)} records the IDs from {@link #getTagTargets()} in {@link BuilderTags}
/// for the registry returned by {@link #getTagRegistry()}. Entries apply when tags load.
public interface TaggableBuilder<Self extends TaggableBuilder<Self>> {

    /** The registry key the tags belong to (such as {@link Registries#ITEM} / {@link Registries#BLOCK}). */
    ResourceKey<? extends Registry<?>> getTagRegistry();

    /** The id of the object being tagged (the builder's registration id). */
    Identifier getLocation();

    /// Defaults to {@link #getLocation()}. Override this method for builders that
    /// register multiple objects, such as source and flowing fluids.
    default List<Identifier> getTagTargets() {
        return List.of(getLocation());
    }

    /// Queues tags in {@link BuilderTags} and returns this builder. Bare names default to the
    /// `minecraft` namespace. A leading `#` is optional; blank entries are ignored.
    @Doc("Adds this object to one or more registry tags, e.g. tag('c:tools/pickaxe') or tag('minecraft:mineable/pickaxe', 'c:my_tag').")
    @Doc("Entries are pending facts about the registered object: they are applied every time tags load (server start and /reload) before ServerEvents.tags listeners run, so scripts can still add or remove entries on top.")
    @Param(name = "tags", value = "tag id(s): 'namespace:name', or plain 'name' for 'minecraft:name'; a leading '#' is tolerated")
    @Return("this builder, for chaining")
    @SuppressWarnings("unchecked")
    default Self tag(String... tags) {
        if (tags == null) {
            return (Self) this;
        }
        for (String raw : tags) {
            Identifier tagId = parseTag(raw);
            if (tagId == null) {
                continue;
            }
            for (Identifier target : getTagTargets()) {
                BuilderTags.record(getTagRegistry(), tagId, target);
            }
        }
        return (Self) this;
    }

    /** Strips an optional {@code '#'} prefix; returns {@code null} for blank input (skipped). */
    private static Identifier parseTag(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.startsWith("#") ? raw.substring(1) : raw;
        if (normalized.isBlank()) {
            return null;
        }
        return Identifier.parse(normalized);
    }
}
