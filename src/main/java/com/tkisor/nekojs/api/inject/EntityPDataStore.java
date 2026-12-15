package com.tkisor.nekojs.api.inject;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/// Provides access to entity persistent data through the platform adapter installed at startup.
/// Script calls use an entity reference; synchronization and tests can use a numeric ID.
public final class EntityPDataStore {

    /// Reads return a copy of the stored tag or an empty tag when absent. Writing an empty
    /// tag removes the key.
    ///
    /// Platforms should override both entity overloads to access the container directly.
    /// During a join callback the entity may not yet be indexed, so ID lookup can miss it.
    public interface Access {
        CompoundTag get(int entityId, String key);

        void set(int entityId, String key, CompoundTag tag);

        /// Reads by numeric ID unless the platform supplies direct entity access.
        default CompoundTag get(Entity entity, String key) {
            return get(entity.getId(), key);
        }

        /// Writes by numeric ID unless the platform supplies direct entity access.
        default void set(Entity entity, String key, CompoundTag tag) {
            set(entity.getId(), key, tag);
        }
    }

    private static volatile Access current = fallback();

    private EntityPDataStore() {}

    /** Fallback before assembly: in-memory storage keyed by entity id (test environments and the early
     * dedicated server). It is not persisted with the save. */
    private static Access fallback() {
        Map<Integer, CompoundTag> memory = new ConcurrentHashMap<>();
        return new Access() {
            @Override
            public CompoundTag get(int entityId, String key) {
                CompoundTag container = memory.get(entityId);
                if (container == null) return new CompoundTag();
//? if >=26 {
                return container.getCompound(key).orElseGet(CompoundTag::new).copy();
//?} else {
                /*return container.getCompound(key).copy();
*///?}
            }

            @Override
            public void set(int entityId, String key, CompoundTag tag) {
                if (tag.isEmpty()) {
                    CompoundTag container = memory.get(entityId);
                    if (container != null) {
                        container.remove(key);
                        if (container.isEmpty()) {
                            memory.remove(entityId);
                        }
                    }
                } else {
                    memory.computeIfAbsent(entityId, ignored -> new CompoundTag()).put(key, tag.copy());
                }
            }
        };
    }

    public static void install(Access access) {
        if (access != null) {
            current = access;
        }
    }

    public static Access get() {
        return current;
    }

    /// Reads a script data tag from the supplied entity.
    public static CompoundTag getPDataTag(Entity entity, String key) {
        return current.get(entity, key);
    }

    /// Updates a script data tag on the supplied entity.
    public static void setPDataTag(Entity entity, String key, CompoundTag tag) {
        current.set(entity, key, tag);
    }

}
