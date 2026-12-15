//? if neoforge {
package com.tkisor.nekojs.platform;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeoForgePlatformTest {
    @Test
    void missingInfoDoesNotChangeTheLoadedModList() {
        Map<String, IModInfo> loaded = new ConcurrentHashMap<>();
        IModInfo known = new ModInfo("known", "Known", "1.0.0");
        loaded.put(known.getId(), known);
        NeoForgePlatform platform = new NeoForgePlatform() {
            @Override
            public Map<String, IModInfo> getMods() {
                return loaded;
            }
        };

        IModInfo missing = platform.getInfo("missing");
        assertEquals("missing", missing.getId());
        assertEquals("missing", missing.getName());
        assertEquals("0.0.0", missing.getVersion());
        assertNotSame(missing, platform.getInfo("missing"));
        assertFalse(platform.isLoaded("missing"));
        assertEquals(Set.of("known"), platform.getList());
        assertTrue(platform.isLoaded("known"));
        assertSame(known, platform.getInfo("known"));
    }
}
//?}
