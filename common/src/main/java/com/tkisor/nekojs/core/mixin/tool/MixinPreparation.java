package com.tkisor.nekojs.core.mixin.tool;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.mixin.MixinLibrarySelection;
import com.tkisor.nekojs.core.mixin.MixinPlan;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.zip.ZipException;

/// Publishes immutable managed mixin archives (NeoForge game libraries and Fabric managed carriers)
/// and atomically selects one for the next launch.
public final class MixinPreparation {
    public static final String CACHE_PREFIX = "nekojs-mixins-auto-";
    private static final int MAX_METADATA_BYTES = 1_048_576;
    private static final Set<String> LEGACY_FORMATS = Set.of("2", "3", "4");
    private MixinPreparation() {}

    private record OwnedArchive(String hash, MixinPlan currentPlan) {
        boolean isCurrent() { return currentPlan != null; }
    }

    public static Path cache(Path game, String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}")) throw MixinPlan.invalid("Invalid managed mixin hash");
        return game.resolve("mods").resolve(CACHE_PREFIX + hash + ".jar");
    }

    /// Returns `true` when this launch must stop before callbacks may be installed.
    public static boolean prepare(Path gameDirectory, MixinPlan.Profile profile, boolean development,
                                  List<MixinPlan> admitted, MixinCompiler.TargetBytes targets,
                                  LanguagePipelineSelection pipelines) throws Exception {
        if (!MixinCarrierWriter.supportsAutoPreparation(profile)) {
            throw MixinPlan.invalid("Automatic preparation requires a supported modern NeoForge or Fabric profile");
        }
        Path game = gameDirectory.toAbsolutePath().normalize();
        Path source = game.resolve("nekojs/mixins");
        if (Files.isSymbolicLink(game.resolve("mods"))) throw MixinPlan.invalid("Managed mixin directory must not be a symbolic link");
        String selected = MixinLibrarySelection.selected(game);
        OwnedArchive previous = selected == null ? null : owned(cache(game, selected));
        if (selected != null && previous == null) throw MixinPlan.invalid("Selected managed mixin library is missing");
        boolean declarations = false;
        if (Files.exists(source)) {
            if (!Files.isDirectory(source)) throw MixinPlan.invalid("Mixin declaration root is not a directory");
            try (var paths = Files.walk(source)) {
                declarations = paths.anyMatch(path -> Files.isRegularFile(path)
                        && (path.toString().endsWith(".mixin.js") || path.toString().endsWith(".mixin.ts")));
            }
        }
        if (!declarations) {
            if (previous == null) return false;
            MixinLibrarySelection.select(game, null);
            return admitted.stream().anyMatch(plan -> plan.hash().equals(previous.hash()));
        }
        if (!development) throw MixinPlan.invalid("Automatic MixinJS preparation is development-only until production mapping acceptance is completed");
        for (var plan : admitted) {
            if (previous == null || !plan.hash().equals(previous.hash())) {
                throw MixinPlan.invalid("Remove manually installed MixinJS artifacts before using automatic workspace preparation");
            }
        }
        var compiled = MixinCompiler.compile(source, profile, targets, pipelines);
        if (previous != null && previous.isCurrent() && previous.currentPlan().equals(compiled.plan())) {
            if (admitted.stream().noneMatch(plan -> plan.equals(previous.currentPlan()))) {
                throw MixinPlan.invalid("The managed mixin library was not admitted by the loader; verify the mods directory and restart");
            }
            return false;
        }
        Path output = cache(game, compiled.plan().hash());
        Files.createDirectories(output.getParent());
        OwnedArchive existing = owned(output);
        if (existing != null && (!existing.isCurrent() || !existing.currentPlan().equals(compiled.plan()))) {
            throw MixinPlan.invalid("Managed mixin library hash collision");
        }
        if (existing == null) {
            Path staging = Files.createTempFile(output.getParent(), CACHE_PREFIX, ".pending");
            try {
                Files.delete(staging); // The writer is create-new; staging never holds user data.
                MixinCarrierWriter.write(staging, compiled.plan(), compiled.sources(), true);
                publishArchive(staging, output, compiled.plan());
            } finally {
                Files.deleteIfExists(staging);
            }
        }
        // Loaded archives can be locked on Windows. Old hashes stay inert, never overwritten.
        MixinLibrarySelection.select(game, compiled.plan().hash());
        return true;
    }

    /// Publishes a completed staging archive into `output` using create-if-absent semantics so a
    /// concurrent file at `output` is never silently overwritten.
    static void publishArchive(Path staging, Path output, MixinPlan expectedPlan) throws Exception {
        try {
            Files.createLink(output, staging);
            return;
        } catch (FileAlreadyExistsException concurrent) {
            verifyPublishedWinner(output, expectedPlan);
            return;
        } catch (UnsupportedOperationException | IOException linkUnsupported) {
            if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
                verifyPublishedWinner(output, expectedPlan);
                return;
            }
            try {
                Files.copy(staging, output);
            } catch (FileAlreadyExistsException concurrent) {
                verifyPublishedWinner(output, expectedPlan);
            }
        }
    }

    private static void verifyPublishedWinner(Path output, MixinPlan expectedPlan) throws Exception {
        OwnedArchive winner = owned(output);
        if (winner == null || !winner.isCurrent() || !winner.currentPlan().equals(expectedPlan)) {
            throw MixinPlan.invalid("Managed mixin library hash collision");
        }
    }

    private static OwnedArchive owned(Path cache) throws Exception {
        if (!Files.exists(cache, LinkOption.NOFOLLOW_LINKS)) return null;
        if (Files.isSymbolicLink(cache) || !Files.isRegularFile(cache)) throw MixinPlan.invalid("Managed mixin cache is not a regular file");
        try (var jar = new JarFile(cache.toFile())) {
            var manifest = jar.getManifest();
            var entry = jar.getJarEntry("META-INF/nekojs/mixin-plan.json");
            if (manifest == null || entry == null || entry.getSize() < 0 || entry.getSize() > MAX_METADATA_BYTES) {
                throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
            }
            var attrs = manifest.getMainAttributes();
            String format = attrs.getValue("NekoJS-Mixin-Format");
            if (format == null || (!MixinCarrierWriter.FORMAT.equals(format) && !LEGACY_FORMATS.contains(format))) {
                throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
            }
            String planJson;
            try (var input = jar.getInputStream(entry)) {
                byte[] bytes = input.readNBytes(MAX_METADATA_BYTES + 1);
                if (bytes.length > MAX_METADATA_BYTES) throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
                planJson = new String(bytes, StandardCharsets.UTF_8);
            }
            if (MixinCarrierWriter.FORMAT.equals(format)) {
                MixinPlan plan = MixinCarrierWriter.JSON.fromJson(planJson, MixinPlan.class);
                if (plan == null || plan.profile() == null || !MixinCarrierWriter.supportsAutoPreparation(plan.profile())) {
                    throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
                }
                verifyOwnedMetadata(jar, attrs, cache, plan.hash(), plan.profile());
                return new OwnedArchive(plan.hash(), plan);
            }
            return ownedLegacy(jar, attrs, cache, planJson);
        } catch (ZipException invalid) {
            throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
        }
    }

    private static OwnedArchive ownedLegacy(JarFile jar, Attributes attrs, Path cache, String planJson) throws Exception {
        JsonElement parsed = JsonParser.parseString(planJson);
        if (!parsed.isJsonObject()) throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
        var obj = parsed.getAsJsonObject();
        var abiEl = obj.get("abi");
        var hashEl = obj.get("hash");
        var profileEl = obj.get("profile");
        if (abiEl == null || !abiEl.isJsonPrimitive() || !abiEl.getAsJsonPrimitive().isNumber()
                || hashEl == null || !hashEl.isJsonPrimitive() || !hashEl.getAsJsonPrimitive().isString()
                || profileEl == null || !profileEl.isJsonObject()) {
            throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
        }
        int abi = abiEl.getAsInt();
        if (abi < 1 || abi > MixinPlan.ABI) {
            throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
        }
        String hash = hashEl.getAsString();
        if (!hash.matches("[0-9a-f]{64}")) {
            throw MixinPlan.invalid("Managed mixin cache owner/hash mismatch");
        }
        MixinPlan.Profile profile = MixinCarrierWriter.JSON.fromJson(profileEl, MixinPlan.Profile.class);
        if (profile == null || !MixinCarrierWriter.supportsAutoPreparation(profile)) {
            throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
        }
        verifyOwnedMetadata(jar, attrs, cache, hash, profile);
        return new OwnedArchive(hash, null);
    }

    private static void verifyOwnedMetadata(JarFile jar, Attributes attrs, Path cache, String hash,
                                            MixinPlan.Profile profile) throws Exception {
        String expectedOwner = "nekojs_mixins_" + hash.substring(0, 16);
        if (!expectedOwner.equals(attrs.getValue("NekoJS-Mixin-Owner"))
                || !hash.equals(attrs.getValue("NekoJS-Mixin-Managed"))
                || !cache.getFileName().toString().equals(CACHE_PREFIX + hash + ".jar")) {
            throw MixinPlan.invalid("Managed mixin cache owner/hash mismatch");
        }
        String fmlModType = attrs.getValue("FMLModType");
        if (MixinCarrierWriter.gameLibrary(profile)) {
            if (!"GAMELIBRARY".equals(fmlModType)
                    || jar.getJarEntry("fabric.mod.json") != null
                    || jar.getJarEntry("META-INF/neoforge.mods.toml") != null) {
                throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
            }
        } else {
            var fabricMeta = jar.getJarEntry("fabric.mod.json");
            if (fmlModType != null
                    || jar.getJarEntry("META-INF/neoforge.mods.toml") != null
                    || fabricMeta == null
                    || fabricMeta.getSize() < 0
                    || fabricMeta.getSize() > MAX_METADATA_BYTES) {
                throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
            }
            JsonElement parsed;
            try (var input = jar.getInputStream(fabricMeta)) {
                byte[] bytes = input.readNBytes(MAX_METADATA_BYTES + 1);
                if (bytes.length > MAX_METADATA_BYTES) throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
                parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            }
            if (!parsed.isJsonObject()) {
                throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
            }
            var obj = parsed.getAsJsonObject();
            var idElement = obj.get("id");
            if (idElement == null || !idElement.isJsonPrimitive() || !expectedOwner.equals(idElement.getAsString())
                    || obj.has("depends")) {
                throw MixinPlan.invalid("Refusing to use an unowned mixin cache file");
            }
        }
    }
}
