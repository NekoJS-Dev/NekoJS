package com.tkisor.nekojs.core.pack.sync;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.compiler.NekoBuiltinCompilers;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.pack.LoadedModPackSource;
import com.tkisor.nekojs.core.pack.ScriptPackState;
import com.tkisor.nekojs.core.pack.tool.PackTools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class PackToolsTest {
    @TempDir Path temporary;

    @Test void bundledEntriesRoundTripWithoutTreatingDeclarationsAsScripts() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "polyglot", List.of(ScriptType.SERVER));
        Path scripts = pack.resolve("server_scripts");
        for (String ext : List.of("ts", "jsx", "tsx", "py")) {
            Files.writeString(scripts.resolve("main." + ext), "answer = 42");
        }
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"polyglot","version":"1.0.0",
                 "entries":{"server":["main.js","main.ts","main.jsx","main.tsx","main.py"]}}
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
        assertFalse(policy.isSupportedScriptFile(scripts.resolve("pack-api.d.ts")));
        assertFalse(new ScriptFilePolicy(compilers, Set.of(".ts")).isSupportedScriptFile(scripts.resolve("UPPER.D.TS")));
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"polyglot","version":"1.0.0","entries":{"server":["pack-api.d.ts"]}}
                """);
        IOException invalid = assertThrows(IOException.class, () -> PackTools.validate(pack, policy));
        assertTrue(invalid.getMessage().contains("entries.server.pack-api.d.ts"));
        assertThrows(IOException.class, () -> PackTools.validate(pack));
    }

    @Test void hostCompilerIsScopedToTheCallingHostAcrossExportAndAdmission() throws Exception {
        Path pack = PackTools.create(temporary.resolve("source"), "custom", List.of(ScriptType.SERVER));
        Files.writeString(pack.resolve("server_scripts/main.fixture"), "const answer = 42");
        Files.writeString(pack.resolve("manifest.json"), """
                {"formatVersion":1,"id":"custom","version":"1.0.0","entries":{"server":["main.fixture"]}}
                """);
        var registry = ScriptCompilerRegistry.createRuntimeRegistry();
        registry.registerLanguage("fixture", Set.of(".fixture"), NekoBuiltinCompilers.JAVASCRIPT);
        registry.freeze();
        var host = new ScriptFilePolicy(registry);
        String hash = PackTools.validate(pack, host).hash();
        assertThrows(IOException.class, () -> PackTools.validate(pack));
        assertTrue(Files.isRegularFile(PackTools.archive(pack, temporary.resolve("host.nekopack"), host)));
        Path jar = PackTools.modJar(pack, temporary.resolve("host.jar"), "neoforge", "26.2", host);
        try (var zip = FileSystems.newFileSystem(jar)) {
            var roots = Map.of("custom", zip.getPath("/nekojs/packs"));
            var admitted = LoadedModPackSource.discover(roots, temporary.resolve("cache"), host);
            assertEquals(1, admitted.size());
            assertEquals(hash, PackTools.validate(admitted.getFirst().root(), host).hash());
            assertThrows(IOException.class, () -> PackTools.validate(admitted.getFirst().root()));
        }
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
