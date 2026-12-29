package com.tkisor.nekojs.core.pack.sync;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.core.pack.LoadedModPackSource;
import com.tkisor.nekojs.core.pack.ScriptPackState;
import com.tkisor.nekojs.core.pack.tool.PackTools;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class PackToolsTest {
    @TempDir Path temporary;

    @Test void authoringAndClientProjectionEnforceTheWirePathBudget() throws Exception {
        Path root = PackTools.create(temporary.resolve("source"), "handbook", List.of(ScriptType.CLIENT));
        String directory = "assets/handbook/" + ("x".repeat(100) + "/").repeat(4);
        Files.createDirectories(root.resolve(directory));
        for (int length : List.of(511, 512, 513)) {
            String name = directory + "a".repeat(length - directory.length() - 4) + ".txt";
            Files.writeString(root.resolve(name), "text");
            var manifest = ClientPackProjection.readManifest(root);
            if (length <= 512) {
                assertTrue(PackTools.validate(root).files().stream().anyMatch(f -> f.relativePath().equals(name)));
                assertTrue(ClientPackProjection.read(root, manifest, "handbook").files().stream()
                        .anyMatch(f -> f.relativePath().equals(name)));
                assertTrue(ClientPackProjection.isClientPath(name));
            } else {
                var error = assertThrows(IOException.class, () -> PackTools.validate(root));
                assertTrue(error.getMessage().contains(name), error.getMessage());
                assertTrue(error.getMessage().contains("512"), error.getMessage());
                var sync = assertThrows(IOException.class, () -> ClientPackProjection.read(root, manifest, "handbook"));
                assertTrue(sync.getMessage().contains(name), sync.getMessage());
                assertFalse(ClientPackProjection.isClientPath(name));
            }
        }
        PackTools.validatePath("server_scripts/" + directory + "s".repeat(100), false);
    }

    @Test void bundledEntriesRoundTripWithoutTreatingDeclarationsAsScripts() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "polyglot", List.of(ScriptType.SERVER));
        Path scripts = pack.resolve("server_scripts");
        for (String ext : List.of("ts", "mts", "cts", "jsx", "tsx", "py")) {
            Files.writeString(scripts.resolve("main." + ext), "answer = 42");
        }
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"polyglot","version":"1.0.0",
                 "entries":{"server":["main.js","main.ts","main.mts","main.cts","main.jsx","main.tsx","main.py"]}}
                """);
        var compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        new NekoCommonBuiltinPlugin().registerScriptCompilers(compilers);
        new PythonTranspilerPlugin().registerScriptCompilers(compilers);
        compilers.freeze();
        var policy = new ScriptFilePolicy(compilers);
        var expected = PackTools.validate(pack, policy);
        assertEquals(expected.hash(), PackTools.validate(pack).hash());
        Path archive = PackTools.archive(pack, temporary.resolve("polyglot.nekopack"));
        Path installed = PackTools.install(archive, temporary.resolve("installed"), false);
        assertEquals(expected.hash(), PackTools.validate(installed, policy).hash());
        assertTrue(Files.exists(installed.resolve("server_scripts/pack-api.d.ts")));
        Path jar = PackTools.modJar(pack, temporary.resolve("polyglot.jar"), "fabric", "26.4");
        try (var zip = FileSystems.newFileSystem(jar)) {
            var roots = Map.of("polyglot", zip.getPath("/nekojs/packs"));
            var admitted = LoadedModPackSource.discover(roots, temporary.resolve("cache"), policy);
            assertEquals(1, admitted.size());
            assertEquals(expected.hash(), PackTools.validate(admitted.getFirst().root(), policy).hash());
            var nativeOnly = new ScriptFilePolicy(ScriptCompilerRegistry.createRuntimeRegistry());
            assertTrue(LoadedModPackSource.discover(roots, temporary.resolve("cache"), nativeOnly).isEmpty());
        }
        for (String extension : List.of(".ts", ".mts", ".cts")) {
            String declaration = "pack-api.d" + extension;
            var file = Files.writeString(scripts.resolve(declaration), "export declare const value: number");
            assertFalse(policy.isSupportedScriptFile(file));
            assertFalse(new ScriptFilePolicy(compilers, Set.of(extension)).isSupportedScriptFile(
                    scripts.resolve(declaration.toUpperCase(java.util.Locale.ROOT))));
            Files.writeString(pack.resolve("manifest.json"), """
                    {"formatVersion":1,"id":"polyglot","version":"1.0.0","entries":{"server":["%s"]}}
                    """.formatted(declaration));
            IOException invalid = assertThrows(IOException.class, () -> PackTools.validate(pack, policy));
            assertTrue(invalid.getMessage().contains("entries.server." + declaration));
            assertThrows(IOException.class, () -> PackTools.validate(pack));
        }
    }

    @Test void hostCompilerIsScopedToTheCallingHostAcrossExportAndAdmission() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "custom", List.of(ScriptType.SERVER));
        Files.writeString(pack.resolve("server_scripts/main.fixture"), "const answer = 42");
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"custom","version":"1.0.0","entries":{"server":["main.fixture"]}}
                """);
        var registry = ScriptCompilerRegistry.createRuntimeRegistry();
        registry.registerLanguage("fixture", Set.of(".fixture"), ScriptCompilersPoint.bundled().capture(".js").compiler());
        registry.freeze();
        var host = new ScriptFilePolicy(registry);
        String hash = PackTools.validate(pack, host).hash();
        assertThrows(IOException.class, () -> PackTools.validate(pack));
        Path archive = PackTools.archive(pack, temporary.resolve("host.nekopack"), host);
        Path installed = PackTools.install(archive, temporary.resolve("installed"), false, host);
        assertEquals(hash, PackTools.validate(installed, host).hash());
        assertThrows(IOException.class, () -> PackTools.install(archive, temporary.resolve("offline"), false));
        Path jar = PackTools.modJar(pack, temporary.resolve("host.jar"), "neoforge", "26.2", host);
        try (var zip = FileSystems.newFileSystem(jar)) {
            var roots = Map.of("custom", zip.getPath("/nekojs/packs"));
            var admitted = LoadedModPackSource.discover(roots, temporary.resolve("cache"), host);
            assertEquals(1, admitted.size());
            assertEquals(hash, PackTools.validate(admitted.getFirst().root(), host).hash());
            assertThrows(IOException.class, () -> PackTools.validate(admitted.getFirst().root()));
        }
    }

    @Test
    @ResourceLock(Resources.TIME_ZONE)
    void archiveBytesDoNotDependOnTheBuildTimeZone() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "sample", List.of(ScriptType.SERVER));
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            Path west = PackTools.archive(pack, temporary.resolve("west.nekopack"));
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
            Path east = PackTools.archive(pack, temporary.resolve("east.nekopack"));
            assertArrayEquals(Files.readAllBytes(west), Files.readAllBytes(east));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test void disabledManifestCanBeArchivedButCannotProduceAnUnusableMod() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "sample", List.of(ScriptType.SERVER));
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"sample","version":"1.0.0","enabled":false,"entries":{"server":["main.js"]}}
                """);
        assertTrue(ScriptPackState.save(pack, true));
        assertTrue(Files.isRegularFile(PackTools.archive(pack, temporary.resolve("sample.nekopack"))));
        for (String loader : List.of("fabric", "neoforge")) {
            Path output = temporary.resolve(loader + ".jar");
            var error = assertThrows(IOException.class, () -> PackTools.modJar(pack, output, loader, "26.4"));
            assertTrue(error.getMessage().contains("enabled"));
            assertFalse(Files.exists(output));
        }
    }

    @Test void selectedDistributionFilesRespectTheArchiveLimitsAndSkipDevelopmentDependencies() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "sample", List.of(ScriptType.SERVER));
        Path scripts = Files.createDirectory(pack.resolve("client_scripts"));
        Files.writeString(scripts.resolve("client.js"), "42");
        Files.writeString(Files.createDirectory(scripts.resolve("node_modules")).resolve("private.js"), "0");
        var dirs = List.of("client_scripts", "assets");
        long remaining = PackSyncClient.MAX_TOTAL_BUNDLE_BYTES - 2;
        assertEquals(List.of("client_scripts/client.js"), PackTools.readFiles(pack, dirs, remaining).stream()
                .map(PackContentFile::relativePath).toList());
        assertThrows(IOException.class, () -> PackTools.readFiles(pack, dirs, remaining + 1));
        assertThrows(IOException.class, () -> PackTools.readFiles(pack, List.of("../source"), 0));
        assertThrows(IOException.class, () -> PackTools.archive(pack, temporary.resolve("full.nekopack")));
    }

    @Test void templateArchiveIsReproducibleInstallationPreservesIntentAndRemovesDeletedContent() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "demopack", List.of(ScriptType.SERVER, ScriptType.CLIENT));
        Files.writeString(pack.resolve("server_scripts/library.js"), "export const answer=42;");
        Path first = PackTools.archive(pack, temporary.resolve("first.nekopack"));
        Path second = PackTools.archive(pack, temporary.resolve("second.nekopack"));
        assertArrayEquals(Files.readAllBytes(first), Files.readAllBytes(second));
        Path installed = PackTools.install(first, temporary.resolve("installed"), false);
        assertEquals(PackTools.validate(pack).hash(), PackTools.validate(installed).hash());
        assertTrue(ScriptPackState.save(installed, false));
        Files.delete(pack.resolve("server_scripts/library.js"));
        Path upgraded = PackTools.archive(pack, temporary.resolve("upgrade.nekopack"));
        PackTools.install(upgraded, installed.getParent(), true);
        assertFalse(Files.exists(installed.resolve("server_scripts/library.js")));
        assertFalse(ScriptPackState.load(installed).enabled());
        assertThrows(IOException.class, () -> PackTools.create(temporary.resolve("source"), "demopack", List.of(ScriptType.SERVER)));
    }

    @Test void upgradePreservesAnUnreadableLocalStateAndItsPackage() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "sample", List.of(ScriptType.SERVER));
        Path archive = PackTools.archive(pack, temporary.resolve("sample.nekopack"));
        Path installed = PackTools.install(archive, temporary.resolve("installed"), false);
        Path local = Files.writeString(installed.resolve("server_scripts/main.js"), "local()");
        Path state = Files.writeString(installed.resolve(ScriptPackState.FILE_NAME), "{broken");
        assertThrows(IOException.class, () -> PackTools.install(archive, installed.getParent(), true));
        assertEquals("{broken", Files.readString(state));
        assertEquals("local()", Files.readString(local));
    }

    @Test void installationFailureRestoresExactOldFilesAndIntent() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "demopack", List.of(ScriptType.SERVER));
        Path original = PackTools.archive(pack, temporary.resolve("original.nekopack"));
        Path installed = PackTools.install(original, temporary.resolve("installed"), false);
        assertTrue(ScriptPackState.save(installed, false));
        String hash = PackTools.validate(installed).hash();
        Files.writeString(pack.resolve("server_scripts/main.js"), "console.info('upgraded');");
        Path upgraded = PackTools.archive(pack, temporary.resolve("upgrade.nekopack"));
        ServerPackCache.failNextCommitForTests(new IOException("injected replacement failure"));
        assertThrows(IOException.class, () -> PackTools.install(upgraded, installed.getParent(), true));
        assertEquals(hash, PackTools.validate(installed).hash());
        assertFalse(ScriptPackState.load(installed).enabled());
    }

    @Test void archivesRejectTraversalPortableCollisionsAndProtectedCacheTargets() throws Exception {
        Path malicious = temporary.resolve("malicious.nekopack");
        try (var zip = new ZipOutputStream(Files.newOutputStream(malicious))) {
            zip.putNextEntry(new ZipEntry("../escaped.js")); zip.write(new byte[]{1}); zip.closeEntry();
        }
        assertThrows(IOException.class, () -> PackTools.install(malicious, temporary.resolve("installed"), false));
        assertFalse(Files.exists(temporary.resolve("escaped.js")));
        Path source = PackTools.create(temporary.resolve("source"), "demopack", List.of(ScriptType.SERVER));
        Path archive = PackTools.archive(source, temporary.resolve("valid.nekopack"));
        assertThrows(IOException.class, () -> PackTools.install(archive, temporary.resolve("server_packs/cache"), false));
        assertThrows(IOException.class, () -> PackTools.validatePath("client_scripts/NUL.js", false));
        assertThrows(IOException.class, () -> PackTools.validatePath("client_scripts/node_modules/lib.js", false));
    }

    @Test void nineJarTargetsKeepContentAndLoaderDiscoveryMaterializesReadOnlySource() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "demopack", List.of(ScriptType.SERVER));
        Files.createDirectories(pack.resolve("assets/demopack"));
        Files.writeString(pack.resolve("assets/demopack/fixture.json"), "{}");
        for (String target : List.of("neoforge:1.21.1", "neoforge:26.1.2", "neoforge:26.2", "neoforge:26.3", "neoforge:26.4", "fabric:26.1.2", "fabric:26.2", "fabric:26.3", "fabric:26.4")) {
            String[] parts = target.split(":"); Path output = temporary.resolve(target.replace(':', '-') + ".jar");
            PackTools.modJar(pack, output, parts[0], parts[1]);
            try (var zip = new ZipFile(output.toFile())) {
                assertNotNull(zip.getEntry("assets/demopack/fixture.json"));
                assertNotNull(zip.getEntry("nekojs/packs/demopack/assets/demopack/fixture.json"));
                String metadata = new String(zip.getInputStream(zip.getEntry(parts[0].equals("fabric") ? "fabric.mod.json" : "META-INF/neoforge.mods.toml")).readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(metadata.contains("nekojs"));
                if (parts[0].equals("neoforge")) assertEquals(parts[1].equals("1.21.1"), metadata.contains("lowcodefml"));
            }
            try (var fileSystem = FileSystems.newFileSystem(output)) {
                var sources = LoadedModPackSource.discover(Map.of("demopack", fileSystem.getPath("/nekojs/packs")), temporary.resolve("cache"));
                assertEquals(1, sources.size(), target);
                assertEquals("MOD:demopack", sources.getFirst().selector());
                assertEquals(PackTools.validate(pack).hash(), PackTools.validate(sources.getFirst().root()).hash());
            }
        }
        assertThrows(IOException.class, () -> PackTools.modJar(pack, temporary.resolve("forge.jar"), "forge", "1.21.1"));
    }
}
