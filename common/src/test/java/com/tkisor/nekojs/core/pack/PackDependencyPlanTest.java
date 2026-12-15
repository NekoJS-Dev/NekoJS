package com.tkisor.nekojs.core.pack;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PackDependencyPlanTest {
    private static final PackDependencyPlan.Environment ENV = new PackDependencyPlan.Environment(
            "neoforge", "26.4", Map.of("jei", "32.2.0.2", "neoforge", "26.4.0.16-beta", "custom", "dev"));

    @BeforeAll static void initialize() { TestPlatformInit.ensureInitialized(); }

    @Test void fourthComponentIsNumericAndOnlyAllowedForMods() {
        var accepted = global("shop", """
                "environment":{"mods":{"jei":">=32 >32.2.0.1 <32.2.0.10","neoforge":"<26.4.0.16","custom":"*"}}
                """);
        assertTrue(PackDependencyPlan.resolve(List.of(accepted), ENV).blocked().isEmpty());
        assertTrue(PackVersion.satisfiesMod("32.2.0.2", "=32.2.0.2"));
        assertFalse(PackVersion.satisfiesMod("32.2.0.2", "=32.2.0"));
        assertThrows(IllegalArgumentException.class, () -> PackVersion.validateRange(">=32.2.0.2"));
        assertThrows(IllegalArgumentException.class, () -> global("demo", "\"environment\":{\"mods\":{\"jei\":\"1.2.3.4.5\"}}"));
        var opaque = global("opaque", "\"environment\":{\"mods\":{\"custom\":\">=1\"}}");
        assertTrue(PackDependencyPlan.resolve(List.of(opaque), ENV).blocked().get(opaque.selector()).contains("unsupported version dev"));
        var properties = PackDescriptor.schema().getAsJsonObject("properties");
        var mods = properties.getAsJsonObject("environment").getAsJsonObject("properties").getAsJsonObject("mods");
        assertTrue(">=32.2.0.2".matches(mods.getAsJsonObject("additionalProperties").get("pattern").getAsString()));
        assertFalse("32.2.0.2".matches(properties.getAsJsonObject("version").get("pattern").getAsString()));
    }

    @Test void cacheRespectsOriginalScopeIncludingQualifiedAndLegacyProviders() {
        var global = cached("packs", "economy", true);
        var world = cached("worldpacks", "economy", true);
        var legacyWorld = cached("worldpacks", "legacy", false);
        var trusted = global("local", "\"dependencies\":{}");
        var providers = List.of(global, world, legacyWorld, trusted);
        var shop = cached("packs", "shop", true);
        var quests = cached("worldpacks", "quests", true);
        for (String key : List.of("WORLD:economy", "SERVER_CACHE:worldpacks:economy", "legacy",
                "GLOBAL:legacy", "SERVER_CACHE:legacy", "GLOBAL:local", "local", "MOD:local")) {
            assertNull(PackDependencyPlan.providerFor(shop, key, providers), key);
        }
        assertSame(global, PackDependencyPlan.providerFor(shop, "economy", providers));
        assertSame(world, PackDependencyPlan.providerFor(quests, "economy", providers));
        assertSame(global, PackDependencyPlan.providerFor(quests, "GLOBAL:economy", providers));
        assertSame(global, PackDependencyPlan.providerFor(quests, "economy", List.of(global)));
        assertSame(legacyWorld, PackDependencyPlan.providerFor(quests, "WORLD:legacy", providers));
    }

    @Test void sameNameLegacySourcesKeepDistinctSelectorsAndListenerPrefixes(@TempDir Path bucket) throws Exception {
        for (String origin : List.of("packs", "worldpacks")) {
            Path provider = Files.createDirectories(bucket.resolve(origin + "_economy"));
            Files.writeString(provider.resolve("manifest.json"), "{\"id\":\"economy\"}");
            Path consumer = Files.createDirectories(bucket.resolve(origin + "_shop"));
            Files.writeString(consumer.resolve("manifest.json"), """
                    {"formatVersion":1,"id":"shop","version":"1.0.0","entries":{},"dependencies":{"economy":"*"}}
                    """);
        }
        var registry = new ScriptPackRegistry();
        var packs = registry.activateServerCachePacks(bucket,
                List.of("packs:economy", "worldpacks:economy", "packs:shop", "worldpacks:shop"));
        assertEquals(List.of("SERVER_CACHE:packs:economy", "SERVER_CACHE:packs:shop",
                "SERVER_CACHE:worldpacks:economy", "SERVER_CACHE:worldpacks:shop"),
                packs.stream().map(ScriptPack::selector).toList());
        var plan = PackDependencyPlan.resolve(packs, ENV, ScriptType.CLIENT);
        assertEquals(4, plan.ordered().size());
        for (String origin : List.of("packs", "worldpacks")) {
            String selector = "SERVER_CACHE:" + origin + ":economy";
            assertEquals(List.of(selector), plan.dependencies().get("SERVER_CACHE:" + origin + ":shop"));
            var provider = packs.stream().filter(pack -> pack.selector().equals(selector)).findFirst().orElseThrow();
            assertEquals("nekojs:client/serverpacks/" + origin + "_economy/", provider.scriptIdPrefix(ScriptType.CLIENT));
        }
    }

    @Test void sharedAndTypedDeclarationsCombineWithoutCrossingScriptTypes() {
        var pack = global("shop", """
                "capabilities":{"provides":["common"],"requires":{"base":["read"]},
                  "startup":{"provides":["register"]},"test":{"requires":{"base":["read","test"]}},
                  "server":{"requires":{"economy":["wallet"]}}}
                """);
        var descriptor = pack.manifest().descriptor();
        assertEquals(List.of("common"), descriptor.capabilities(ScriptType.CLIENT).provides());
        assertEquals(List.of("common", "register"), descriptor.capabilities(ScriptType.STARTUP).provides());
        assertEquals(List.of("read", "test"), descriptor.capabilities(ScriptType.TEST).requires().get("base"));
        assertFalse(descriptor.capabilities(ScriptType.CLIENT).requires().containsKey("economy"));
        var fields = PackDescriptor.schema().getAsJsonObject("properties").getAsJsonObject("capabilities").getAsJsonObject("properties");
        for (ScriptType type : ScriptType.all()) assertTrue(fields.getAsJsonObject(type.name).getAsJsonObject("properties").has("requires"));
        for (String bad : List.of("\"typo\":{}", "\"client\":{\"server\":{}}",
                "\"server\":{\"provides\":[\"x\",\"x\"]}", "\"startup\":{\"requires\":{\"?\":[]}}")) {
            assertThrows(IllegalArgumentException.class, () -> global("demo", "\"capabilities\":{" + bad + "}"));
        }
    }

    @Test void clientDistributionUsesClientRequirementsAndDefersEnvironmentChecks() {
        var provider = global("hud", "\"environment\":{\"mods\":{\"client_mod\":\"*\"}}");
        var consumer = global("display", """
                "capabilities":{"client":{"requires":{"hud":["draw"]}},"server":{"requires":{"missing":["wallet"]}}}
                """);
        var packs = List.of(consumer, provider);
        assertTrue(PackDependencyPlan.resolve(packs, ENV, ScriptType.SERVER).blocked().get(consumer.selector()).contains("missing"));
        assertTrue(PackDependencyPlan.resolve(packs, ENV, ScriptType.CLIENT).blocked().get(consumer.selector()).contains("client_mod"));
        assertEquals(List.of(provider, consumer), PackDependencyPlan.forDistribution(packs).ordered());
        assertTrue(PackDependencyPlan.forDistribution(List.of(consumer)).blocked().containsKey(consumer.selector()));
    }

    @Test void oppositeProviderOrdersOnClientAndServerDoNotFormACycle(
            @TempDir(cleanup = CleanupMode.NEVER) Path directory) throws Exception {
        try (var fixture = new PackActivationTest.Fixture(directory)) {
            dualPack(fixture.paths.packsRoot(), "economy", """
                    {"server":{"provides":["wallet"]},"client":{"requires":{"shop":["hud"]}}}
                    """, "Pack.provide('wallet', () => 42);", "Recorder.record(Pack.require('shop','hud')({}));");
            dualPack(fixture.paths.packsRoot(), "shop", """
                    {"server":{"requires":{"economy":["wallet"]}},"client":{"provides":["hud"]}}
                    """, "Recorder.record('paid' + Pack.require('economy','wallet')({}));", "Pack.provide('hud', () => 'drawn');");
            fixture.root.createScriptManager(ScriptType.CLIENT).discoverScripts();
            for (ScriptType type : List.of(ScriptType.SERVER, ScriptType.CLIENT)) {
                var result = fixture.root.reloadPack(type, null);
                assertTrue(result.success(), result.toString());
                assertTrue(result.waiting().isEmpty(), result.toString());
            }
            assertEquals(1, fixture.recorder.calls("paid42"));
            assertEquals(1, fixture.recorder.calls("drawn"));
        }
    }

    private static void dualPack(Path root, String id, String capabilities, String server, String client) throws Exception {
        Path pack = root.resolve(id);
        Files.writeString(Files.createDirectories(pack.resolve("server_scripts")).resolve("main.js"), server);
        Files.writeString(Files.createDirectories(pack.resolve("client_scripts")).resolve("main.js"), client);
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"%s","version":"1.0.0","entries":{"client":["main.js"],"server":["main.js"]},
                 "capabilities":%s}
                """.formatted(id, capabilities));
    }

    private static ScriptPack cached(String origin, String id, boolean versioned) {
        var manifest = versioned ? global(id, "\"dependencies\":{}").manifest() :
                ScriptPackManifest.parse(JsonParser.parseString("{}").getAsJsonObject(), id);
        return new ScriptPack(id, id, manifest.version(), ScriptPackScope.SERVER_CACHE, Path.of(origin + "_" + id), true, manifest);
    }

    private static ScriptPack global(String id, String fields) {
        String json = """
                {"formatVersion":1,"id":"%s","version":"1.0.0","entries":{"client":[],"server":[],"startup":[],"test":[]},%s}
                """.formatted(id, fields);
        var manifest = ScriptPackManifest.parse(JsonParser.parseString(json).getAsJsonObject(), id);
        return new ScriptPack(id, id, manifest.version(), ScriptPackScope.GLOBAL, Path.of(id), true, manifest);
    }
}
