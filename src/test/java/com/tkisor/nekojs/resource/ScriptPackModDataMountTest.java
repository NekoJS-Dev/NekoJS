package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.core.pack.PackDependencyPlan;
import com.tkisor.nekojs.core.pack.ScriptPack;
import net.minecraft.server.packs.PackType;
import com.tkisor.nekojs.core.pack.ScriptPackManifest;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScriptPackModDataMountTest {
    @TempDir Path temporary;

    @Test void nativeModDataDoesNotRequestADuplicateDirectoryMount() throws Exception {
        Files.createDirectories(temporary.resolve("data"));
        Files.writeString(temporary.resolve("manifest.json"), "{\"id\":\"content\"}");
        var manifest = ScriptPackManifest.load(temporary, "content");
        assertFalse(ScriptPackDataManager.hasDataPacks(List.of(pack(ScriptPackScope.MOD, manifest))));
        assertTrue(ScriptPackDataManager.hasDataPacks(List.of(pack(ScriptPackScope.GLOBAL, manifest))));
        assertTrue(ScriptPackDataManager.hasDataPacks(List.of(pack(ScriptPackScope.WORLD, manifest))));
        assertTrue(ScriptPackDataManager.hasDataPacks(List.of(pack(ScriptPackScope.MOD, manifest), pack(ScriptPackScope.WORLD, manifest))));
    }

    @Test void resourceLayersRequireTheSameDependenciesOnBothLoaders() throws Exception {
        var environment = new PackDependencyPlan.Environment("neoforge", "1.21.1", java.util.Map.of());
        var global = directory("global", ScriptPackScope.GLOBAL, "MOD:lib", true);
        var mod = directory("lib", ScriptPackScope.MOD, "", true);
        var world = directory("overlay", ScriptPackScope.WORLD, "GLOBAL:global", true);
        var disabled = directory("disabled", ScriptPackScope.GLOBAL, "", false);
        var blocked = directory("blocked", ScriptPackScope.WORLD, "disabled", true);
        var missing = directory("broken", ScriptPackScope.GLOBAL, "missing", true);
        var remote = directory("remote", ScriptPackScope.SERVER_CACHE, "", true);
        var sources = List.of(global, disabled, missing, mod, world, blocked, remote);
        assertEquals(List.of(global, world), ScriptPackResources.select(sources, PackType.SERVER_DATA, environment));
        assertEquals(List.of(global, world, remote), ScriptPackResources.select(sources, PackType.CLIENT_RESOURCES, environment));
        assertTrue(ScriptPackResources.select(List.of(global, world), PackType.SERVER_DATA, environment).isEmpty());
    }

    @Test void onlyRunnableWorldScriptsNeedAPassBeforeTheWorldDataReload() throws Exception {
        var environment = new PackDependencyPlan.Environment("neoforge", "1.21.1", java.util.Map.of());
        var global = directory("global", ScriptPackScope.GLOBAL, "", true);
        var blocked = directory("blocked", ScriptPackScope.WORLD, "missing", true);
        var disabled = directory("disabled", ScriptPackScope.WORLD, "", false);
        Files.writeString(temporary.resolve("manifest.json"), """
                {"id":"content","formatVersion":1,"version":"1.0.0","entries":{}}
                """);
        var dataOnly = pack(ScriptPackScope.WORLD, ScriptPackManifest.load(temporary, "content"));
        assertFalse(ScriptPackResources.hasWorldServerScripts(PackDependencyPlan.resolve(
                List.of(global, blocked, disabled, dataOnly), environment)));
        var world = directory("world", ScriptPackScope.WORLD, "GLOBAL:global", true);
        assertTrue(ScriptPackResources.hasWorldServerScripts(PackDependencyPlan.resolve(
                List.of(global, world), environment)));
    }

    @Test void dataChangesAndRemovingTheLastLayerInvalidateTheRevision() throws Exception {
        var pack = directory("content", ScriptPackScope.GLOBAL, "", true);
        var path = pack.root().resolve("data/recipe.json");
        Files.writeString(path, "one");
        var initial = ScriptPackDataManager.dataSignature(List.of(pack));
        assertEquals(initial, ScriptPackDataManager.dataSignature(List.of(pack)));
        Files.writeString(path, "two");
        assertNotEquals(initial, ScriptPackDataManager.dataSignature(List.of(pack)));
        assertEquals("", ScriptPackDataManager.dataSignature(List.of()));
    }

    private ScriptPack directory(String id, ScriptPackScope scope, String dependency, boolean enabled) throws Exception {
        Path root = temporary.resolve(id);
        Files.createDirectories(root.resolve("data"));
        Files.createDirectories(root.resolve("assets"));
        String dependencies = dependency.isEmpty() ? "" : "\"" + dependency + "\":\"*\"";
        Files.writeString(root.resolve("manifest.json"), """
                {"id":"%s","formatVersion":1,"version":"1.0.0","entries":{"server":["main.js"]},"dependencies":{%s}}
                """.formatted(id, dependencies));
        var manifest = java.util.Objects.requireNonNull(ScriptPackManifest.load(root, id));
        return new ScriptPack(id, id, "1.0.0", scope, root, enabled, manifest);
    }

    private ScriptPack pack(ScriptPackScope scope, ScriptPackManifest manifest) {
        return new ScriptPack("content", "content", "1.0.0", scope, temporary, true, manifest);
    }
}
