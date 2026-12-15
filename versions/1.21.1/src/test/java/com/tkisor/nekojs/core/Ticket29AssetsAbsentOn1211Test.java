package com.tkisor.nekojs.core;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.bindings.event.client.ClientEvents;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.PlatformCapability;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/// Minecraft 1.21.1 exposes `ClientEvents.generateAssets` and `ClientEvents.lang`
/// without the typed `Assets` binding.
class Ticket29AssetsAbsentOn1211Test {

    @BeforeAll
    static void initPlatform() {
        // Initialize Platform first because ScriptType needs the game paths.
        try {
            Platform.init(new StubPlatform());
        } catch (RuntimeException ignored) {
            // another test already initialized Platform
        }
    }

    /** Production registration path (same entry the bootstrap BindingsPoint collection uses). */
    private static BindingRegistry.BindingRegistryImpl productionBindings(ScriptType scriptType) {
        BindingRegistry.BindingRegistryImpl registry = new BindingRegistry.BindingRegistryImpl(scriptType).scopedTo("nekojs");
        new NekoJSCorePlugin().registerBinding(registry);
        return registry;
    }

    @Test
    void bothEventsExistButTheAssetsBindingIsAbsent() {
        assertNull(productionBindings(ScriptType.CLIENT).viewRegistered().get("Assets"),
                "1.21.1 must NOT expose the Assets typed binding (existing >=26-only difference,"
                        + " recorded explicitly by the ticket 29 capability table)");

        assertEquals("generateAssets", ClientEvents.GENERATE_ASSETS.eventName());
        assertEquals("ClientEvents", ClientEvents.GENERATE_ASSETS.groupName());
        assertEquals(ScriptType.CLIENT, ClientEvents.GENERATE_ASSETS.scriptType());
        assertEquals("lang", ClientEvents.LANG.eventName());
        assertEquals("ClientEvents", ClientEvents.LANG.groupName());
        assertEquals(ScriptType.CLIENT, ClientEvents.LANG.scriptType());
    }

    private static final class StubPlatform implements IPlatform {
        @Override
        public boolean isClient() {
            return true;
        }

        @Override
        public boolean isDevelopment() {
            return true;
        }

        @Override
        public String getMcVersion() {
            return "1.21.1";
        }

        @Override
        public Path getGameDir() {
            return TestGameDirs.unique("nekojs-ticket29-1211-assets");
        }

        @Override
        public String getLoaderId() {
            return "test";
        }

        @Override
        public String getLoaderVersion() {
            return "0";
        }

        @Override
        public Map<String, IModInfo> getMods() {
            return Map.of();
        }

        @Override
        public IModInfo getInfo(String modID) {
            return null;
        }

        @Override
        public Set<PlatformCapability> capabilities() {
            return Set.of();
        }
    }
}
