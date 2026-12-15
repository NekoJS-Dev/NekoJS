package com.tkisor.nekojs.wrapper.pdata;

import com.tkisor.nekojs.api.inject.EntityPDataStore;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.world.entity.Entity;

/// Persist policy outside the script payload so edit, clear and replaceTag cannot publish private data.
record PDataSyncPolicy(CompoundTag rules) {
    private static final String STORE = "NekoJSPDataSyncPolicy";
    private static final String INTERVAL = "interval";
    private static final String FIELD = "field:";
    private static final ByteTag OWNER = ByteTag.valueOf((byte) 1);
    private static final ByteTag SERVER = ByteTag.valueOf((byte) 2);

    static PDataSyncPolicy load(Entity entity) {
        return new PDataSyncPolicy(EntityPDataStore.getPDataTag(entity, STORE));
    }

    void save(Entity entity) {
        EntityPDataStore.setPDataTag(entity, STORE, rules);
    }

    void visibility(String key, String mode) {
        if (key == null || mode == null) throw invalid();
        switch (mode) {
            case "public" -> rules.remove(FIELD + key);
            case "owner" -> rules.put(FIELD + key, OWNER);
            case "server" -> rules.put(FIELD + key, SERVER);
            default -> throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("[NEKO-5369] Expected a PData key and visibility public, owner or server");
    }

    void interval(int ticks) {
        if (ticks < 1) throw new IllegalArgumentException("[NEKO-5369] PData sync interval must be at least one tick");
        if (ticks == 1) rules.remove(INTERVAL);
        else rules.putInt(INTERVAL, ticks);
    }

    int interval() {
        return rules.get(INTERVAL) instanceof IntTag value ? Math.max(1, (int) PersistentDataJS.unpack(value)) : 1;
    }

    /// Unknown rules fail closed. Values are shared only with the detached store snapshot.
    CompoundTag visible(CompoundTag data, boolean self) {
        if (rules.isEmpty()) return data;
        CompoundTag result = new CompoundTag();
        for (String key : PersistentDataJS.keys(data)) {
            var rule = rules.get(FIELD + key);
            if (rule == null || (self && OWNER.equals(rule))) result.put(key, data.get(key));
        }
        return result;
    }
}
