package com.tkisor.nekojs.core.api.facade;

import com.tkisor.nekojs.api.registry.RegistryQueryService;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Checks Java iteration over registry entry IDs. Script proxy iteration is tested separately.
class RegistryViewIterableTest {

    private static final RegistryQueryService STUB = new RegistryQueryService() {
        @Override
        public boolean hasRegistry(String registryId) {
            return true;
        }

        @Override
        public List<String> all(String registryId) {
            return List.of("minecraft:stone", "minecraft:dirt", "minecraft:sand");
        }

        @Override
        public boolean has(String registryId, String id) {
            return true;
        }

        @Override
        public List<String> tag(String registryId, String tagId) {
            return List.of();
        }
    };

    @Test
    void defaultIteratorWalksAllEntryIds() {
        var view = new DefaultRegistryView(STUB, "minecraft:item");
        var collected = new ArrayList<String>();
        for (String id : view) collected.add(id);
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:sand"), collected);
    }
}
