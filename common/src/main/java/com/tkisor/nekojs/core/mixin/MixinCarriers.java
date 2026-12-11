package com.tkisor.nekojs.core.mixin;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** Reads only native-loader-admitted plans. Pending source declarations never become runtime slots. */
public final class MixinCarriers {
    private static final int MAX_PLAN_BYTES = 1_048_576;
    private static final Set<String> LEGACY_FORMATS = Set.of("2", "3", "4");

    private record PlanArchive(String json, Manifest manifest) {}

    private MixinCarriers() {}
    public static List<MixinPlan> discover() { return discover(Platform.instance()); }
    static List<MixinPlan> discover(IPlatform platform) {
        var result = readAdmitted(platform, false);
        validate(platform, result);
        return result;
    }

    /** Loader-admitted plans before profile validation, rejecting legacy ABIs. */
    public static List<MixinPlan> readAdmitted() { return readAdmitted(Platform.instance(), false); }

    /**
     * Loader-admitted plans for workspace preparation: skips known legacy managed formats (2/3/4)
     * and legacy ABI 1/2 carriers with valid owner/hash identity so automatic preparation can
     * upgrade or retire them cleanly.
     */
    public static List<MixinPlan> readAdmittedForPreparation() { return readAdmitted(Platform.instance(), true); }
    static List<MixinPlan> readAdmittedForPreparation(IPlatform platform) { return readAdmitted(platform, true); }

    private static List<MixinPlan> readAdmitted(IPlatform platform, boolean skipLegacy) {
        if (!platform.isMixinJsEnabled()) return List.of();
        var result = new LinkedHashMap<URI, MixinPlan>();
        platform.visitLoadedMixinPlans((mod, uri) -> {
            if (result.containsKey(uri)) return;
            try {
                PlanArchive archive = readPlanArchive(uri);
                if (skipLegacy) {
                    JsonElement parsed = JsonParser.parseString(archive.json());
                    if (parsed.isJsonObject()) {
                        JsonObject obj = parsed.getAsJsonObject();
                        if (isLegacyManagedArchive(archive.manifest(), obj, mod) || isLegacyAbiPlan(obj, mod)) {
                            return;
                        }
                    }
                }
                MixinPlan plan = new Gson().fromJson(archive.json(), MixinPlan.class);
                if (plan == null || !mod.equals("nekojs_mixins_" + plan.hash().substring(0, 16))) throw MixinPlan.invalid("Carrier owner/hash identity mismatch");
                result.put(uri, plan);
            } catch (Exception failure) {
                throw new IllegalArgumentException("[NEKO-4090] Installed mixin carrier rejected: " + mod, failure);
            }
        });
        return List.copyOf(result.values());
    }

    private static PlanArchive readPlanArchive(URI uri) throws IOException {
        if ("jar".equalsIgnoreCase(uri.getScheme())) {
            String raw = uri.getRawSchemeSpecificPart();
            int separator = raw == null ? -1 : raw.indexOf("!/");
            if (separator < 0) throw MixinPlan.invalid("Carrier URI has no archive boundary");
            URI archiveUri = URI.create(raw.substring(0, separator));
            if ("file".equalsIgnoreCase(archiveUri.getScheme())) {
                String rawEntry = raw.substring(separator + 2);
                while (rawEntry.startsWith("/")) rawEntry = rawEntry.substring(1);
                String entryName = URI.create("file:///" + rawEntry).getPath().substring(1);
                // Open an isolated JarFile handle per read so concurrent callers never race on a shared ZipFS.
                try (var jar = new JarFile(Path.of(archiveUri).toFile())) {
                    var entry = jar.getJarEntry(entryName);
                    if (entry == null) throw MixinPlan.invalid("Carrier plan entry not found: " + entryName);
                    if (entry.getSize() > MAX_PLAN_BYTES) throw MixinPlan.invalid("Carrier plan exceeds the size limit");
                    Manifest manifest = jar.getManifest();
                    try (var input = jar.getInputStream(entry)) {
                        return new PlanArchive(readBoundedUtf8(input), manifest);
                    }
                }
            }
        }
        Path path = Path.of(uri);
        if (Files.size(path) > MAX_PLAN_BYTES) throw MixinPlan.invalid("Carrier plan exceeds the size limit");
        String json;
        try (var input = Files.newInputStream(path)) {
            json = readBoundedUtf8(input);
        }
        return new PlanArchive(json, readSiblingManifest(path));
    }

    private static Manifest readSiblingManifest(Path planPath) throws IOException {
        Path parent = planPath.getParent();
        if (parent == null || parent.getFileName() == null || !"nekojs".equals(parent.getFileName().toString())) {
            return null;
        }
        Path metaInf = parent.getParent();
        if (metaInf == null || metaInf.getFileName() == null || !"META-INF".equals(metaInf.getFileName().toString())) {
            return null;
        }
        Path manifestPath = metaInf.resolve("MANIFEST.MF");
        if (!Files.isRegularFile(manifestPath)) {
            return null;
        }
        if (Files.size(manifestPath) > MAX_PLAN_BYTES) {
            throw MixinPlan.invalid("Carrier manifest exceeds the size limit");
        }
        try (var input = Files.newInputStream(manifestPath)) {
            return new Manifest(input);
        }
    }

    private static String readBoundedUtf8(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_PLAN_BYTES + 1);
        if (bytes.length > MAX_PLAN_BYTES) throw MixinPlan.invalid("Carrier plan exceeds the size limit");
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static boolean isLegacyManagedArchive(Manifest manifest, JsonObject obj, String mod) {
        if (manifest == null) return false;
        var attrs = manifest.getMainAttributes();
        String format = attrs.getValue("NekoJS-Mixin-Format");
        if (format == null || !LEGACY_FORMATS.contains(format)) return false;
        String managed = attrs.getValue("NekoJS-Mixin-Managed");
        if (managed == null || !managed.matches("[0-9a-f]{64}")) return false;
        String expectedOwner = "nekojs_mixins_" + managed.substring(0, 16);
        if (!expectedOwner.equals(attrs.getValue("NekoJS-Mixin-Owner")) || !expectedOwner.equals(mod)) {
            return false;
        }
        JsonElement hashEl = obj.get("hash");
        return hashEl != null && hashEl.isJsonPrimitive() && hashEl.getAsJsonPrimitive().isString()
                && managed.equals(hashEl.getAsString());
    }

    private static boolean isLegacyAbiPlan(JsonObject obj, String mod) {
        JsonElement abiEl = obj.get("abi");
        JsonElement hashEl = obj.get("hash");
        if (abiEl == null || !abiEl.isJsonPrimitive() || !abiEl.getAsJsonPrimitive().isNumber()) return false;
        int abi;
        try {
            abi = abiEl.getAsInt();
        } catch (NumberFormatException ignored) {
            return false;
        }
        if (abi != 1 && abi != 2) return false;
        if (hashEl == null || !hashEl.isJsonPrimitive() || !hashEl.getAsJsonPrimitive().isString()) return false;
        String hash = hashEl.getAsString();
        return hash.matches("[0-9a-f]{64}") && mod.equals("nekojs_mixins_" + hash.substring(0, 16));
    }

    static void validate(IPlatform platform, List<MixinPlan> result) {
        if (!result.isEmpty() && !platform.isDevelopment()) {
            throw MixinPlan.invalid("Experimental MixinJS carriers are development-only until production mapping acceptance is completed");
        }
        if (!result.isEmpty()) {
            var profile = currentProfile(platform);
            var hooks = new HashSet<String>();
            var replacementHooks = new ArrayList<MixinPlan.Hook>();
            for (var plan : result) {
                if (!profile.equals(plan.profile())) throw MixinPlan.invalid("Installed carrier profile mismatch: " + plan.hash());
                for (var hook : plan.hooks()) {
                    if (!hooks.add(hook.id())) throw MixinPlan.invalid("Duplicate installed hook: " + hook.id());
                    if ("REDIRECT".equals(hook.kind()) || "MODIFY_CONSTANT".equals(hook.kind())) {
                        for (var existing : replacementHooks) {
                            if (MixinPlan.overlapsReplacement(existing, hook)) {
                                throw MixinPlan.invalid("Overlapping " + hook.kind() + " replacement site across installed carriers in "
                                        + hook.target() + "." + hook.selector() + ": "
                                        + existing.id() + " conflicts with " + hook.id());
                            }
                        }
                        replacementHooks.add(hook);
                    }
                }
            }
        }
    }
    public static MixinPlan.Profile currentProfile() { return currentProfile(Platform.instance()); }
    private static MixinPlan.Profile currentProfile(IPlatform platform) {
        return new MixinPlan.Profile(platform.getMcVersion(), platform.getLoaderId(), platform.getLoaderVersion(),
                "runtime", platform.isClient() ? "client" : "server");
    }
}
