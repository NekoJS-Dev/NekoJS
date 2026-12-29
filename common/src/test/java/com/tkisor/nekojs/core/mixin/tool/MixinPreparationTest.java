package com.tkisor.nekojs.core.mixin.tool;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import com.tkisor.nekojs.core.mixin.MixinPlan;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;
import static org.objectweb.asm.Opcodes.*;

class MixinPreparationTest {
    @TempDir Path game;
    private static final LanguagePipelineSelection BUNDLED = LanguagePipelineSelection.bundled();
    private static final MixinPlan.Profile PROFILE = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
    private static final String SOURCE = "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', target => { target.inject('health()F', 'demo:health', build => { build.at = 'RETURN'; }); });";

    @Test void managedDeclarationsUseTheConfiguredFrontendBeforePublishingACarrier() throws Exception {
        var calls = new ArrayList<CompileOptions>();
        var registry = ScriptCompilersPoint.createBundledRegistry();
        registry.registerFrontend("example:mixin", "1", "typescript", Set.of(".ts"), (path, text, options) -> {
            assertEquals("demo.mixin.ts", path.getFileName().toString());
            assertEquals("custom declaration", text);
            calls.add(options);
            return ScriptCompileResult.codeOnly(SOURCE);
        }, new FrontendSemantics(FrontendSemantics.JAVASCRIPT_SOURCE, FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of()));
        registry.freeze();
        var config = new SandboxConfigLoader().load(Files.writeString(game.resolve("engine.toml"), """
                [languagePipelines.".ts"]
                frontend = "example:mixin"
                """), false);
        var pipelines = LanguagePipelineSelection.standalone(registry, config);
        var source = Files.createDirectories(game.resolve("nekojs/mixins")).resolve("demo.mixin.ts");
        Files.writeString(source, "custom declaration");
        assertTrue(MixinPreparation.prepare(game, PROFILE, true, List.of(), name -> target(), pipelines));
        assertEquals(List.of(CompileOptions.builtin(CompileOptions.Purpose.MIXIN_DECLARATION)), calls);
        assertEquals("demo:health", cached().hooks().getFirst().id());
    }

    @Test void firstLaunchRestartAdmissionUpdateAndRemovalAreSeparate() throws Exception {
        assertFalse(prepare(List.of()));
        source(SOURCE);
        assertTrue(prepare(List.of()));
        var first = cached();
        assertThrows(IllegalArgumentException.class, () -> prepare(List.of()));
        assertFalse(prepare(List.of(first)));
        source(SOURCE + "\n// Structural source change");
        assertTrue(prepare(List.of(first)));
        var next = cached();
        assertNotEquals(first.hash(), next.hash());
        assertFalse(prepare(List.of(next)));
        Files.delete(game.resolve("nekojs/mixins/demo.mixin.js"));
        assertTrue(prepare(List.of(next)));
        assertNull(MixinLibrarySelection.selected(game));
        assertTrue(Files.exists(MixinPreparation.cache(game, next.hash())));
        assertFalse(prepare(List.of()));
    }

    @Test void failedCompilationAndConflictingManualPlansPreserveTheInstalledCache() throws Exception {
        source(SOURCE); assertTrue(prepare(List.of()));
        var first = cached(); byte[] original = Files.readAllBytes(cache());
        source("Java.type('java.lang.System');");
        assertThrows(Exception.class, () -> prepare(List.of(first)));
        assertArrayEquals(original, Files.readAllBytes(cache()));
        source(SOURCE);
        var manual = new MixinPlan(first.abi(), first.profile(), "a".repeat(64), first.hooks());
        assertThrows(IllegalArgumentException.class, () -> prepare(List.of(manual)));
        assertArrayEquals(original, Files.readAllBytes(cache()));
        assertThrows(IllegalArgumentException.class, () -> MixinPreparation.prepare(game, PROFILE, false, List.of(first), name -> target(), BUNDLED));
        assertArrayEquals(original, Files.readAllBytes(cache()));
    }

    @Test void updatePreservesAnOpenLoaderArchiveUntilRestart() throws Exception {
        source(SOURCE); assertTrue(prepare(List.of())); var first = cached();
        try (var archive = new JarFile(cache().toFile()); var filesystem = FileSystems.newFileSystem(cache())) {
            source(SOURCE + "\n// Updated while the loader retains the old archive");
            assertTrue(prepare(List.of(first)));
            assertNotEquals(first.hash(), cached().hash());
            assertNotNull(archive.getEntry("META-INF/nekojs/mixin-plan.json"));
            assertTrue(Files.exists(filesystem.getPath("/META-INF/nekojs/mixin-plan.json")));
        }
    }

    @Test void unownedCacheIsNeverReplacedOrRemoved() throws Exception {
        MixinLibrarySelection.select(game, "a".repeat(64));
        Files.createDirectories(cache().getParent()); Files.writeString(cache(), "user data");
        assertThrows(Exception.class, () -> prepare(List.of()));
        source(SOURCE);
        assertThrows(Exception.class, () -> prepare(List.of()));
        assertEquals("user data", Files.readString(cache()));
    }

    @Test void invalidSelectionIsPreservedAndFailedCompilationCannotChangeSelection() throws Exception {
        source(SOURCE); assertTrue(prepare(List.of())); var first = cached();
        source("throw new Error('invalid');");
        assertThrows(Exception.class, () -> prepare(List.of(first)));
        assertEquals(first.hash(), MixinLibrarySelection.selected(game));
        Path pointer = game.resolve(MixinLibrarySelection.DIRECTORY).resolve("active");
        Files.writeString(pointer, "user data");
        assertThrows(Exception.class, () -> prepare(List.of(first)));
        assertEquals("user data", Files.readString(pointer));
    }

    @Test void profileChangePublishesANewSelectionBeforeRuntimeAdmission() throws Exception {
        source(SOURCE); assertTrue(prepare(List.of())); var first = cached();
        var changed = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.72", "runtime", "client");
        assertTrue(MixinPreparation.prepare(game, changed, true, List.of(first), name -> target(), BUNDLED));
        var next = cached(); assertNotEquals(first.hash(), next.hash());
        assertFalse(MixinPreparation.prepare(game, changed, true, List.of(next), name -> target(), BUNDLED));
    }

    @Test void nativeModernNeoForgeIdentitiesUseGameLibrariesWithoutNormalizingTheExactProfile() throws Exception {
        for (var profile : List.of(
                new MixinPlan.Profile("26.2", "neoforge", "26.2.0.57", "runtime", "server"),
                new MixinPlan.Profile("26.3", "neoforge", "26.3.0.119", "runtime", "server"),
                new MixinPlan.Profile("26.3.0", "neoforge", "26.3.0.119", "runtime", "server"),
                new MixinPlan.Profile("26.4", "neoforge", "26.4.0.16-beta", "runtime", "server"),
                new MixinPlan.Profile("26.4.0", "neoforge", "26.4.0.16-beta", "runtime", "server"))) {
            Path isolated = Files.createTempDirectory(game, "neoforge-" + profile.minecraft() + "-");
            Path decl = isolated.resolve("nekojs/mixins/demo.mixin.js");
            Files.createDirectories(decl.getParent());
            Files.writeString(decl, SOURCE);
            assertTrue(MixinPreparation.prepare(isolated, profile, true, List.of(), name -> target(), BUNDLED));
            Path jarPath = MixinPreparation.cache(isolated, MixinLibrarySelection.selected(isolated));
            try (var archive = new JarFile(jarPath.toFile());
                 var input = archive.getInputStream(archive.getJarEntry("META-INF/nekojs/mixin-plan.json"))) {
                var plan = MixinCarrierWriter.JSON.fromJson(
                        new String(input.readAllBytes(), StandardCharsets.UTF_8), MixinPlan.class);
                assertEquals(profile, plan.profile());
                assertEquals("GAMELIBRARY", archive.getManifest().getMainAttributes().getValue("FMLModType"));
                assertNull(archive.getEntry("META-INF/neoforge.mods.toml"));
            }
        }
    }

    @Test void onlySupportedModernProfilesCanPrepareAutomatically() {
        var legacyNeoForge = new MixinPlan.Profile("1.21.1", "neoforge", "21.1.227", "runtime", "client");
        assertThrows(IllegalArgumentException.class, () -> MixinPreparation.prepare(game, legacyNeoForge, true, List.of(), name -> target(), BUNDLED));
        var legacyFabric = new MixinPlan.Profile("1.21.1", "fabric", "0.19.3", "runtime", "client");
        assertThrows(IllegalArgumentException.class, () -> MixinPreparation.prepare(game, legacyFabric, true, List.of(), name -> target(), BUNDLED));
    }

    @Test void fabricModernProfilesPrepareAdmitUpgradeAndRetireCleanly() throws Exception {
        for (var profile : List.of(
                new MixinPlan.Profile("26.1.2", "fabric", "0.19.3", "runtime", "client"),
                new MixinPlan.Profile("26.2", "fabric", "0.19.3", "runtime", "server"),
                new MixinPlan.Profile("26.3", "fabric", "0.20.1", "runtime", "server"),
                new MixinPlan.Profile("26.4", "fabric", "0.20.1", "runtime", "server"))) {
            Path isolated = Files.createTempDirectory(game, "fabric-" + profile.minecraft() + "-");
            Path decl = isolated.resolve("nekojs/mixins/demo.mixin.js");
            Files.createDirectories(decl.getParent());
            Files.writeString(decl, SOURCE);

            assertTrue(MixinPreparation.prepare(isolated, profile, true, List.of(), name -> target(), BUNDLED));
            String firstHash = MixinLibrarySelection.selected(isolated);
            assertNotNull(firstHash);
            Path firstJar = MixinPreparation.cache(isolated, firstHash);
            MixinPlan firstPlan;
            try (var jar = new JarFile(firstJar.toFile())) {
                var attrs = jar.getManifest().getMainAttributes();
                assertEquals(MixinCarrierWriter.FORMAT, attrs.getValue("NekoJS-Mixin-Format"));
                assertEquals("nekojs_mixins_" + firstHash.substring(0, 16), attrs.getValue("NekoJS-Mixin-Owner"));
                assertEquals(firstHash, attrs.getValue("NekoJS-Mixin-Managed"));
                assertNull(attrs.getValue("FMLModType"));
                assertNull(jar.getEntry("META-INF/neoforge.mods.toml"));
                assertNotNull(jar.getEntry("nekojs/generated/mixins/p" + firstHash + "/BootstrapPlugin.class"));

                var fabricMeta = JsonParser.parseString(
                        new String(jar.getInputStream(jar.getJarEntry("fabric.mod.json")).readAllBytes(),
                                StandardCharsets.UTF_8)).getAsJsonObject();
                assertEquals("nekojs_mixins_" + firstHash.substring(0, 16), fabricMeta.get("id").getAsString());
                assertEquals(profile.side(), fabricMeta.get("environment").getAsString());
                assertFalse(fabricMeta.has("depends"), "managed Fabric auto-jar must omit depends");

                firstPlan = MixinCarrierWriter.JSON.fromJson(
                        new String(jar.getInputStream(jar.getJarEntry("META-INF/nekojs/mixin-plan.json")).readAllBytes(),
                                StandardCharsets.UTF_8), MixinPlan.class);
            }
            assertEquals(MixinPlan.ABI, firstPlan.abi());
            assertEquals(profile, firstPlan.profile());
            assertFalse(MixinPreparation.prepare(isolated, profile, true, List.of(firstPlan), name -> target(), BUNDLED));

            // Loader version upgrade publishes a new auto-jar while keeping the old archive intact.
            var upgraded = new MixinPlan.Profile(profile.minecraft(), "fabric", "0.19.4", "runtime", profile.side());
            assertTrue(MixinPreparation.prepare(isolated, upgraded, true, List.of(firstPlan), name -> target(), BUNDLED));
            String secondHash = MixinLibrarySelection.selected(isolated);
            assertNotEquals(firstHash, secondHash);
            assertTrue(Files.exists(firstJar));

            // Removing all declarations clears selection while retaining the archive on disk.
            Files.delete(decl);
            MixinPlan secondPlan;
            try (var jar = new JarFile(MixinPreparation.cache(isolated, secondHash).toFile());
                 var input = jar.getInputStream(jar.getJarEntry("META-INF/nekojs/mixin-plan.json"))) {
                secondPlan = MixinCarrierWriter.JSON.fromJson(
                        new String(input.readAllBytes(), StandardCharsets.UTF_8), MixinPlan.class);
            }
            assertTrue(MixinPreparation.prepare(isolated, upgraded, true, List.of(secondPlan), name -> target(), BUNDLED));
            assertNull(MixinLibrarySelection.selected(isolated));
            assertTrue(Files.exists(MixinPreparation.cache(isolated, secondHash)));
            assertFalse(MixinPreparation.prepare(isolated, upgraded, true, List.of(), name -> target(), BUNDLED));
        }
    }

    @Test void fabricOwnershipCheckRejectsManualCarrierCopiedIntoCachePath() throws Exception {
        var profile = new MixinPlan.Profile("26.1.2", "fabric", "0.19.3", "runtime", "client");
        source(SOURCE);
        var compiled = MixinCompiler.compile(game.resolve("nekojs/mixins"), profile, name -> target(), BUNDLED);
        Path manualCache = MixinPreparation.cache(game, compiled.plan().hash());
        MixinCarrierWriter.write(manualCache, compiled.plan(), compiled.sources(), false);
        MixinLibrarySelection.select(game, compiled.plan().hash());
        assertThrows(IllegalArgumentException.class,
                () -> MixinPreparation.prepare(game, profile, true, List.of(), name -> target(), BUNDLED));
    }

    @Test void abi3HooksPrepareAndSerializeCleanly() throws Exception {
        source("""
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.inject('health()F', 'demo:tail-hp', build => {
                        build.at = 'TAIL';
                        build.priority = 750;
                    });
                    target.modifyConstant('health()F', 'demo:const-hp', build => {
                        build.floatValue = 1.0;
                    });
                    target.redirect('health()F', 'demo:redir-hp', build => {
                        build.target = 'Ldemo/Helper;scale(F)F';
                        build.invokeStatic = true;
                    });
                });
                """);
        assertTrue(MixinPreparation.prepare(game, PROFILE, true, List.of(), name -> richTarget(), BUNDLED));
        var plan = cached();
        assertEquals(3, plan.abi());
        assertEquals(3, plan.hooks().size());
        assertEquals("MODIFY_CONSTANT", plan.hooks().get(0).kind());
        assertEquals("REDIRECT", plan.hooks().get(1).kind());
        assertTrue(plan.hooks().get(1).invokeStatic());
        assertEquals(750, plan.hooks().get(2).priority());
        try (var jar = new JarFile(cache().toFile())) {
            assertEquals("5", jar.getManifest().getMainAttributes().getValue("NekoJS-Mixin-Format"));
        }
    }

    @Test void legacyFormat2Through4ManagedArchivesUpgradeAndRetireCleanly() throws Exception {
        for (var profile : List.of(
                PROFILE,
                new MixinPlan.Profile("26.1.2", "fabric", "0.19.3", "runtime", "client"))) {
            for (String format : List.of("2", "3", "4")) {
                int legacyAbi = switch (format) {
                    case "2" -> 1;
                    case "3" -> 2;
                    default -> 3;
                };
                Path isolated = Files.createTempDirectory(game, "legacy-f" + format + "-" + profile.loader() + "-");
                String legacyHash = format.repeat(64);
                Path legacyJar = writeLegacyManagedJar(isolated, profile, legacyHash, format, legacyAbi);
                MixinLibrarySelection.select(isolated, legacyHash);

                // With declarations present, preparation upgrades the legacy archive to Format 5 / ABI 3.
                Path decl = isolated.resolve("nekojs/mixins/demo.mixin.js");
                Files.createDirectories(decl.getParent());
                Files.writeString(decl, SOURCE);
                assertTrue(MixinPreparation.prepare(isolated, profile, true, List.of(), name -> target(), BUNDLED));
                String upgradedHash = MixinLibrarySelection.selected(isolated);
                assertNotNull(upgradedHash);
                assertNotEquals(legacyHash, upgradedHash);
                assertTrue(Files.exists(legacyJar));
                try (var upgraded = new JarFile(MixinPreparation.cache(isolated, upgradedHash).toFile())) {
                    assertEquals("5",
                            upgraded.getManifest().getMainAttributes().getValue("NekoJS-Mixin-Format"));
                }

                // With declarations removed, preparation retires a selected legacy archive cleanly.
                Files.delete(decl);
                MixinLibrarySelection.select(isolated, legacyHash);
                assertFalse(MixinPreparation.prepare(isolated, profile, true, List.of(), name -> target(), BUNDLED));
                assertNull(MixinLibrarySelection.selected(isolated));
                assertTrue(Files.exists(legacyJar));
            }
        }

        // Unknown/unsupported formats are still rejected as unowned.
        Path unknownRoot = Files.createTempDirectory(game, "legacy-unknown-");
        String unknownHash = "9".repeat(64);
        writeLegacyManagedJar(unknownRoot, PROFILE, unknownHash, "1", 1);
        MixinLibrarySelection.select(unknownRoot, unknownHash);
        assertThrows(IllegalArgumentException.class,
                () -> MixinPreparation.prepare(unknownRoot, PROFILE, true, List.of(), name -> target(), BUNDLED));
    }

    @Test void publishArchiveNeverOverwritesExistingUnownedOrConflictingTarget() throws Exception {
        source(SOURCE);
        var compiled = MixinCompiler.compile(game.resolve("nekojs/mixins"), PROFILE, name -> target(), BUNDLED);
        Path output = MixinPreparation.cache(game, compiled.plan().hash());
        Files.createDirectories(output.getParent());

        // Pre-existing unowned file at target must not be overwritten.
        Files.writeString(output, "unowned content");
        Path staging = output.getParent().resolve("staging-unowned.pending");
        MixinCarrierWriter.write(staging, compiled.plan(), compiled.sources(), true);
        try {
            assertThrows(IllegalArgumentException.class,
                    () -> MixinPreparation.publishArchive(staging, output, compiled.plan()));
            assertEquals("unowned content", Files.readString(output));
        } finally {
            Files.deleteIfExists(staging);
        }

        // Concurrent winner with identical valid owned archive is accepted without overwriting.
        Files.delete(output);
        MixinCarrierWriter.write(output, compiled.plan(), compiled.sources(), true);
        byte[] winnerBytes = Files.readAllBytes(output);
        Path staging2 = output.getParent().resolve("staging-winner.pending");
        MixinCarrierWriter.write(staging2, compiled.plan(), compiled.sources(), true);
        try {
            assertDoesNotThrow(() -> MixinPreparation.publishArchive(staging2, output, compiled.plan()));
            assertArrayEquals(winnerBytes, Files.readAllBytes(output));
        } finally {
            Files.deleteIfExists(staging2);
        }
    }

    private static Path writeLegacyManagedJar(Path gameDir, MixinPlan.Profile profile, String hash,
                                              String format, int abi) throws Exception {
        Path jarPath = MixinPreparation.cache(gameDir, hash);
        Files.createDirectories(jarPath.getParent());
        String owner = "nekojs_mixins_" + hash.substring(0, 16);
        var manifest = new Manifest();
        var attrs = manifest.getMainAttributes();
        attrs.putValue("Manifest-Version", "1.0");
        attrs.putValue("NekoJS-Mixin-Format", format);
        attrs.putValue("NekoJS-Mixin-Owner", owner);
        attrs.putValue("NekoJS-Mixin-Managed", hash);
        if (MixinCarrierWriter.gameLibrary(profile)) {
            attrs.putValue("FMLModType", "GAMELIBRARY");
        }
        String planJson = """
                {
                  "abi": %d,
                  "profile": {"minecraft": "%s", "loader": "%s", "loaderVersion": "%s", "namespace": "%s", "side": "%s"},
                  "hash": "%s",
                  "hooks": []
                }
                """.formatted(abi, profile.minecraft(), profile.loader(), profile.loaderVersion(),
                profile.namespace(), profile.side(), hash);
        try (var out = new JarOutputStream(Files.newOutputStream(jarPath), manifest)) {
            out.putNextEntry(new JarEntry("META-INF/nekojs/mixin-plan.json"));
            out.write(planJson.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            if (!MixinCarrierWriter.gameLibrary(profile)) {
                String fabricJson = """
                        {"schemaVersion": 1, "id": "%s", "version": "1.0.0", "environment": "%s"}
                        """.formatted(owner, profile.side());
                out.putNextEntry(new JarEntry("fabric.mod.json"));
                out.write(fabricJson.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return jarPath;
    }

    private boolean prepare(List<MixinPlan> admitted) throws Exception {
        return MixinPreparation.prepare(game, PROFILE, true, admitted, name -> target(), BUNDLED);
    }
    private Path cache() throws Exception { return MixinPreparation.cache(game, MixinLibrarySelection.selected(game)); }
    private void source(String text) throws Exception {
        Path path = game.resolve("nekojs/mixins/demo.mixin.js"); Files.createDirectories(path.getParent()); Files.writeString(path, text);
    }
    private MixinPlan cached() throws Exception {
        try (var jar = new JarFile(cache().toFile()); var input = jar.getInputStream(jar.getJarEntry("META-INF/nekojs/mixin-plan.json"))) {
            return MixinCarrierWriter.JSON.fromJson(new String(input.readAllBytes(), StandardCharsets.UTF_8), MixinPlan.class);
        }
    }
    static byte[] target() {
        var writer = new ClassWriter(0); writer.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        writer.visitMethod(ACC_PUBLIC, "health", "()F", null, null).visitEnd(); writer.visitEnd(); return writer.toByteArray();
    }
    static byte[] richTarget() {
        var writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        var mv = writer.visitMethod(ACC_PUBLIC, "health", "()F", null, null);
        mv.visitCode();
        mv.visitInsn(FCONST_1);
        mv.visitMethodInsn(INVOKESTATIC, "demo/Helper", "scale", "(F)F", false);
        mv.visitInsn(FRETURN);
        mv.visitMaxs(0, 0); mv.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
