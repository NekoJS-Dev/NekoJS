package com.tkisor.nekojs.network;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks the loader entry points in source: register payloads only at initialization,
/// never on script reload. Fabric exposes a limited payload set without editor sync.
class NetworkRegistrationSourceTraceTest {

    // ---- Locating the repo root (a node test runs with CWD versions/<node>; walk up to the controller script) ----

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(dir.resolve("src"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("cannot locate repo root from " + Path.of("").toAbsolutePath());
    }

    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }

    /** Keeps code lines only, dropping javadoc and line-comment lines: a class name inside a comment
     * is not a wiring reference. */
    private static String codeLinesOnly(String source) {
        StringBuilder out = new StringBuilder(source.length());
        for (String line : source.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("*") || trimmed.startsWith("/*") || trimmed.startsWith("//")) {
                continue;
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int index = 0;
        while ((index = haystack.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private record Registrations(int installs, int fabricFiles, int fabricCalls, List<String> forbidden) {
        private static final Registrations CURRENT = scan();

        private static Registrations scan() {
            Path root = repoRoot();
            Path fabric = root.resolve("src/fabric");
            Path fabricMain = fabric.resolve("java");
            List<Path> roots = new ArrayList<>(List.of(root.resolve("src/main/java"),
                    root.resolve("common/src/main/java"), fabric));
            try (Stream<Path> versions = Files.list(root.resolve("versions"))) {
                versions.map(path -> path.resolve("src/main/java")).filter(Files::isDirectory).forEach(roots::add);
            } catch (IOException e) {
                throw new IllegalStateException("cannot list version sources", e);
            }

            int installs = 0;
            int fabricFiles = 0;
            int fabricCalls = 0;
            List<String> forbidden = new ArrayList<>();
            for (Path dir : roots) {
                try (Stream<Path> walk = Files.walk(dir)) {
                    for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                        String source = read(file);
                        if (file.startsWith(fabric)) {
                            String code = codeLinesOnly(source);
                            if (code.contains("ScriptSyncFiles")) forbidden.add("editor sync: " + file);
                            if (code.contains("FetchScriptContent")) forbidden.add("editor fetch: " + file);
                            if (!file.startsWith(fabricMain)) continue;
                            fabricFiles++;
                            fabricCalls += countOccurrences(source, "PayloadTypeRegistry.");
                        }
                        installs += countOccurrences(source, "PlayPacketDispatchers.install(");
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("cannot walk " + dir, e);
                }
            }
            return new Registrations(installs, fabricFiles, fabricCalls, List.copyOf(forbidden));
        }
    }

    // ---- Registration happens only at the loader's own initialization ----

    @Test
    void neoforgeRegistrationLivesInLoaderEventSubscriber() {
        String source = read(repoRoot().resolve("src/main/java/com/tkisor/nekojs/network/NekoJSNetwork.java"));
        assertTrue(source.contains("@EventBusSubscriber(modid = NekoJS.MODID"),
                "payload registration must stay in the FML event subscriber (loader-native timing)");
        assertTrue(source.contains("RegisterPayloadHandlersEvent"),
                "payload registration must hook the loader's payload registration event");
        assertEquals(1, countOccurrences(source, "PlayPacketDispatchers.install("),
                "the dispatcher is assembled exactly once in the NeoForge network entry");
    }

    /** Pins the registration direction of each payload on the NeoForge side: S2C, bidirectional, or configuration-phase S2C. */
    @Test
    void neoforgePayloadDirectionsStayOnLegacyRegistration() {
        String source = read(repoRoot().resolve("src/main/java/com/tkisor/nekojs/network/NekoJSNetwork.java"));
        List<String> expectedDirections = List.of(
                "registrar.playToClient(ShowErrorListPacket.TYPE",
                "registrar.playToClient(PDataSyncPacket.TYPE",
                "registrar.playToClient(PDataDeltaPacket.TYPE",
                "registrar.playToClient(ClientDataSyncPacket.TYPE",
                "registrar.configurationToClient(PackHashListPayload.TYPE",
                "registrar.configurationToClient(PackBundlePayload.TYPE",
                "registrar.optional().configurationToClient(PackCacheExchange.Query.TYPE",
                "registrar.optional().configurationToServer(PackCacheExchange.Reply.TYPE");
        for (String line : expectedDirections) {
            assertTrue(source.contains(line), "NeoForge registration line missing: " + line);
        }
        // The version facade handles differences in the bidirectional registration signature.
        assertTrue(source.contains("McPlatformCompat.get().registerScriptPayload(registrar)"),
                "the bidirectional script payload must be registered through the version compat facade");
    }

    /** Pins the registration direction of the explicit fabric subset. */
    @Test
    void fabricPayloadDirectionsStayOnLegacyRegistration() {
        Path root = repoRoot();
        String play = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricPlayNetwork.java"));
        assertTrue(play.contains("PayloadTypeRegistry.serverboundPlay().register("),
                "script channel must stay serverbound-registered on fabric");
        assertTrue(play.contains("PayloadTypeRegistry.clientboundPlay().register("),
                "script channel / client data must stay clientbound-registered on fabric");
        String pdata = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricPDataSync.java"));
        assertTrue(pdata.contains("PayloadTypeRegistry.clientboundPlay().register("),
                "pdata sync must stay clientbound on fabric");
        assertEquals(1, countOccurrences(pdata, "PayloadTypeRegistry.clientboundPlay().register(PDataDeltaPacket.TYPE"));
        assertFalse(pdata.contains("serverboundPlay()"));
        String pack = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricPackSync.java"));
        assertEquals(3, countOccurrences(pack, "PayloadTypeRegistry.clientboundConfiguration().register("),
                "hashes, cache query and bundle must be configuration-phase clientbound on Fabric");
        assertEquals(1, countOccurrences(pack, "PayloadTypeRegistry.serverboundConfiguration().register("));
        assertTrue(pack.contains("ServerConfigurationNetworking.registerGlobalReceiver(PackCacheExchange.Reply.TYPE"));
    }

    @Test
    void dispatcherInstallAppearsExactlyOncePerLoaderInMainSources() {
        assertEquals(2, Registrations.CURRENT.installs(),
                "expected exactly two dispatcher installs in main sources (NeoForge NekoJSNetwork + FabricPlayNetwork)");
    }

    @Test
    void fabricRegistrationRunsOnceFromLoaderEntrypoints() {
        Path root = repoRoot();
        String mod = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricMod.java"));
        assertEquals(1, countOccurrences(mod, "FabricPlayNetwork.registerServer();"),
                "FabricPlayNetwork.registerServer must be called exactly once (mod entrypoint)");
        assertTrue(mod.indexOf("void onInitialize()") < mod.indexOf("FabricPlayNetwork.registerServer();"),
                "the single registerServer call must live inside onInitialize");

        String client = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricClient.java"));
        assertEquals(1, countOccurrences(client, "FabricPlayNetwork.registerClient();"),
                "FabricPlayNetwork.registerClient must be called exactly once (client entrypoint)");
    }

    @Test
    void reloadAndCommandPathsContainNoPayloadRegistration() {
        Path root = repoRoot();
        List<Path> reloadFacing = List.of(
                root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommandSupport.java"),
                root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"),
                root.resolve("common/src/main/java/com/tkisor/nekojs/core/lifecycle/NekoRuntimeRoot.java"),
                root.resolve("common/src/main/java/com/tkisor/nekojs/script/ScriptManager.java"));
        for (Path path : reloadFacing) {
            String code = codeLinesOnly(read(path));
            for (String token : List.of("PlayPacketDispatchers.install", "PayloadTypeRegistry",
                    "registerGlobalReceiver", "playBidirectional", "playToClient", "configurationToClient")) {
                assertFalse(code.contains(token),
                        () -> path.getFileName() + " must not contain network registration call '" + token + "'");
            }
        }
    }

    // ---- The explicit fabric subset ----

    @Test
    void fabricRegistersExactlyTheExplicitPayloadSubset() {
        assertTrue(Registrations.CURRENT.fabricFiles() > 0);
        assertEquals(10, Registrations.CURRENT.fabricCalls(),
                "Fabric payload type registrations must stay the explicit ten calls / nine types");
    }

    @Test
    void fabricOmitsEditorSyncPackets() {
        assertEquals(List.of(), Registrations.CURRENT.forbidden(),
                "editor sync packets must stay out of Fabric main and test sources");
    }

    @Test
    void fabricScriptChannelReceiversHopMainThreadBeforeNeutralDispatch() {
        String source = read(repoRoot().resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricPlayNetwork.java"));
        // Both receivers, server and client, must hop to the platform main thread before entering the
        // neutral dispatch core.
        Pattern receiverHop = Pattern.compile(
                "context\\.(server|client)\\(\\)\\.execute\\(\\(\\) ->\\s*[^;]*NetworkMessageHandler\\.post(Server|Client)Event");
        Matcher matcher = receiverHop.matcher(source);
        int hopped = 0;
        while (matcher.find()) {
            hopped++;
        }
        assertEquals(2, hopped,
                "both fabric script-channel receivers must hop the platform main thread before neutral dispatch");
        assertEquals(2, countOccurrences(source, "NetworkMessageHandler.post"),
                "every dispatch into NetworkMessageHandler on fabric must be inside a main-thread hop");
    }
}
