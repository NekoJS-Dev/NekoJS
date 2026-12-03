package com.tkisor.nekojs.wrapper.event.server;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VillagerTradeLifecycleSourceTraceTest {

    @Test
    void supportedListenersWireInitialCollectionAndServerStopCleanup() throws Exception {
        assertLifecycleWiring(read("src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java"),
                "villagerTradeDomain()");
        assertLifecycleWiring(read("versions/1.21.1/src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java"),
                "villagerTradeDomain()");
        assertLifecycleWiring(read("src/fabric/java/com/tkisor/nekojs/fabric/event/FabricServerEventBindings.java"),
                "resolveVillagerTradeDomainOwner");
    }

    @Test
    void resourceReloadReplaysThroughTheRootOwnerWithoutLegacyStagingHooks() throws Exception {
        String modern = read("src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java");
        String classic = read("versions/1.21.1/src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java");
        String fabric = read("src/fabric/java/com/tkisor/nekojs/fabric/event/FabricServerEventBindings.java");
        assertTrue(modern.contains("owner.replayAfterResourceReload()"));
        assertTrue(!modern.contains("VillagerTradeManager") && !classic.contains("VillagerTradeManager"));
        assertTrue(classic.contains("owner.replayAfterResourceReload()"));
        assertTrue(classic.contains("EventPriority.LOWEST"), "replay must follow NeoForge's pool rebuild");
        assertTrue(classic.contains("UpdateCause.SERVER_DATA_LOAD"), "client tag packets must not rewrite server pools");
        assertTrue(fabric.contains("villagerTradeDomain.replayAfterResourceReload()"),
                "Fabric must replay villager trades after server resource reload");
        assertTrue(fabric.contains("if (!client)"),
                "Fabric TAGS_LOADED replay must ignore client-side tag packets");
    }

    @Test
    void fabricAssemblyWiresDomainOwnerAndBuiltinPlugin() throws Exception {
        String fabricMod = read("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricMod.java");
        String fabricPlugins = read("src/fabric/java/com/tkisor/nekojs/fabric/FabricPluginLoader.java");
        assertTrue(fabricMod.contains("VillagerTradeDomainOwner"),
                "NekoJSFabricMod must register VillagerTradeDomainOwner");
        assertTrue(fabricMod.contains("VillagerTradesFacade.install(villagerTrades.state())"),
                "NekoJSFabricMod must install VillagerTradeDomainState into VillagerTradesFacade");
        assertFalse(fabricMod.contains("VillagerTradeUnavailableDomainOwner"),
                "NekoJSFabricMod must not wire the legacy unavailable owner");
        assertTrue(fabricPlugins.contains("VillagerTradesPlugin.class"),
                "FabricPluginLoader must register VillagerTradesPlugin");
    }

    private static String read(String relativePath) throws Exception {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null) {
            if (Files.isRegularFile(directory.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(directory.resolve("src"))) {
                return Files.readString(directory.resolve(relativePath), StandardCharsets.UTF_8);
            }
            directory = directory.getParent();
        }
        throw new IllegalStateException("cannot locate repository root from " + Path.of("").toAbsolutePath());
    }

    private static void assertLifecycleWiring(String source, String resolverToken) {
        int startup = source.indexOf("villagerTradeDomain.applyInitialPlan(server)");
        int stop = source.indexOf("villagerTradeDomain.clearServer()");
        assertTrue(startup >= 0, "server startup must apply the initial Villager Trades plan");
        assertTrue(stop >= 0, "server stop must clear the Villager Trades binding");
        assertTrue(source.indexOf(resolverToken) >= 0,
                "the listener must resolve the root-owned Villager Trades domain");
    }
}
