package com.tkisor.nekojs.platform;

import com.tkisor.nekojs.api.spec.PlatformAvailability;
import com.tkisor.nekojs.api.spec.PlatformAvailabilityMatcher;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Contract/spec coverage gate running on each node's real compiled output.
///
/// **Owner**: the Managed Surface/Probe owner defines the spec; the build convention owner owns
/// the wiring.
///
/// **Input**: the `com.tkisor.nekojs.api.spec.inject.*` interfaces actually compiled onto this
/// node's classpath (the spec declarations: `@PlatformAvailability` dimensions plus `neko$`
/// methods) and `com.tkisor.nekojs.api.inject.*Extension` (the platform implementation side).
///
/// **Per-item output**: each spec's canonical availability description, whether this node requires
/// it (evaluated via [PlatformAvailabilityMatcher] against the node's real loader and Minecraft
/// version), its implementation side, and the override status of every `neko$` method, compared
/// line by line against the read-only baseline `/nekojs/platform-gates/spec-coverage-<loader>.txt`.
/// The run also writes `build/nekojs-gates/spec-coverage-<node>.json` for CI aggregation.
@Tag("platform-gate")
class PlatformSpecContractGateTest {

    private static final String SPEC_PACKAGE = "com.tkisor.nekojs.api.spec.inject";
    private static final String IMPL_PACKAGE = "com.tkisor.nekojs.api.inject";
    private static final String FIXTURE_DIR = "/nekojs/platform-gates/";
    private static final String REPORT_DIR = "build/nekojs-gates";

    @Test
    void specCoverageMatchesReadonlyFixtureAndReportsGaps() throws Exception {
        String loader = loaderId();
        String node = nodeId();
        String mcVersion = mcVersion();
        String mcPredicate = minecraftPredicate();
        assertTrue(!"unknown".equals(loader),
                "Node must resolve its loader from classpath (FabricPlatform/NeoForgePlatform)");
        assertTrue(node != null && !node.isBlank(),
                "Gate must know which node it is running on (Gradle injects -Dnekojs.node=<node>)");
        assertTrue(PlatformAvailabilityMatcher.isValidVersion(mcVersion),
                "Gate must receive a valid Minecraft version (Gradle injects -Dnekojs.mc=<mcVersion>), got: "
                        + mcVersion);
        assertTrue(mcPredicate != null,
                "Node must expose its Minecraft dependency predicate from packaged metadata (fabric.mod.json / neoforge.mods.toml)");

        List<Class<?>> specs = specs();
        assertTrue(specs.size() >= 10, "Unexpected spec interface count (expected >= 10): " + specs.size());

        Map<String, String> rows = new TreeMap<>();
        List<String> gaps = new ArrayList<>();

        for (Class<?> spec : specs) {
            PlatformAvailability availability = spec.getAnnotation(PlatformAvailability.class);
            String scope = PlatformAvailabilityMatcher.describe(availability);
            boolean required = PlatformAvailabilityMatcher.matches(availability, loader, mcVersion);
            Class<?> impl = implementor(spec);

            if (impl == null) {
                rows.put(spec.getName() + "|impl", spec.getSimpleName() + " | scope=" + scope
                        + " | required=" + required + " | impl=NONE | "
                        + (required ? "required on " + loader + " but no *Extension extends it"
                                    : "not required on " + loader));
                if (required) {
                    gaps.add("missing-contract spec=" + spec.getName() + " node=" + node
                            + " loader=" + loader + " mc=" + mcVersion
                            + " scope=" + scope + " owner=Managed Surface/Probe owner"
                            + " :: spec availability requires this node to implement it, but no *Extension in api.inject directly extends it");
                }
                continue;
            }

            rows.put(spec.getName() + "|impl", spec.getSimpleName() + " | scope=" + scope
                    + " | required=" + required + " | impl=" + impl.getSimpleName()
                    + " | extends=" + spec.getSimpleName());

            for (Method method : spec.getDeclaredMethods()) {
                if (!method.getName().startsWith("neko$")) continue;
                boolean declared = declares(impl, method);
                String methodName = method.getName() + "(" + method.getParameterCount() + ")";
                rows.put(spec.getName() + "#" + methodName, spec.getSimpleName() + "#" + methodName
                        + " | impl=" + impl.getSimpleName() + " | "
                        + (declared ? "declared-by-impl" : "inherits-sentinel-default"));
                if (!declared) {
                    gaps.add("missing-method spec=" + spec.getName() + " method=" + methodName
                            + " node=" + node + " loader=" + loader + " impl=" + impl.getName()
                            + " owner=Managed Surface/Probe owner"
                            + " :: implementation interface does not declare this method and would inherit the sentinel UnsupportedOperationException");
                }
            }
        }

        emitReport(node, loader, mcVersion, mcPredicate, rows, gaps);

        String fixturePath = FIXTURE_DIR + "spec-coverage-" + loader + ".txt";
        assertEquals(normalize(readFixture(fixturePath)), normalize(String.join("\n", rows.values())),
                "Spec coverage baseline drifted (fixture=" + fixturePath
                        + "). Verify the spec/implementation change is intentional before updating the baseline.");

        assertTrue(gaps.isEmpty(), "Contract/spec gate failed (node=" + node + ", loader=" + loader
                + ", mc=" + mcVersion + ", owner=Managed Surface/Probe owner; full report: "
                + REPORT_DIR + "/spec-coverage-" + node + ".json):\n" + String.join("\n", gaps));
    }

    // ---- Per-item report output ----

    private static void emitReport(String node, String loader, String mcVersion, String mcPredicate,
                                   Map<String, String> rows, List<String> gaps) throws IOException {
        Path dir = Path.of(REPORT_DIR);
        Files.createDirectories(dir);
        StringBuilder json = new StringBuilder();
        json.append("{\n  \"check\": \"spec-coverage\",\n");
        json.append("  \"owner\": \"Managed Surface/Probe owner; build convention owner (wiring)\",\n");
        json.append("  \"node\": \"").append(node).append("\",\n");
        json.append("  \"loader\": \"").append(loader).append("\",\n");
        json.append("  \"mcVersion\": \"").append(mcVersion).append("\",\n");
        json.append("  \"minecraftDependency\": \"").append(mcPredicate).append("\",\n");
        json.append("  \"rows\": [\n");
        int i = 0;
        for (String value : rows.values()) {
            json.append("    ").append(jsonString(value)).append(++i < rows.size() ? ",\n" : "\n");
        }
        json.append("  ],\n  \"failures\": [\n");
        for (int j = 0; j < gaps.size(); j++) {
            json.append("    ").append(jsonString(gaps.get(j))).append(j + 1 < gaps.size() ? ",\n" : "\n");
        }
        json.append("  ]\n}\n");
        Files.writeString(dir.resolve("spec-coverage-" + node + ".json"), json.toString());
    }

    private static String jsonString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    // ---- Node facts (injected properties + packaged metadata, not hardcoded) ----

    /// Node identity (Gradle injects `-Dnekojs.node=<node>`): reports are written per node so
    /// different MC nodes of the same loader do not overwrite each other.
    private static String nodeId() {
        return System.getProperty("nekojs.node");
    }

    /// Node Minecraft version (Gradle injects `-Dnekojs.mc=<mcVersion>` from `deps.minecraft`).
    private static String mcVersion() {
        return System.getProperty("nekojs.mc");
    }

    private static String loaderId() {
        if (loadQuiet("com.tkisor.nekojs.platform.FabricPlatform") != null) return "fabric";
        if (loadQuiet("com.tkisor.nekojs.platform.NeoForgePlatform") != null) return "neoforge";
        return "unknown";
    }

    /// The `minecraft` dependency predicate in the node's packaging metadata: the real declaration
    /// of the MC range the node supports.
    private static String minecraftPredicate() {
        String fabric = readResource("/fabric.mod.json");
        if (fabric != null) {
            Matcher depends = Pattern.compile("\"depends\"\\s*:\\s*\\{([^}]*)\\}").matcher(fabric);
            if (depends.find()) {
                Matcher mc = Pattern.compile("\"minecraft\"\\s*:\\s*\"([^\"]+)\"").matcher(depends.group(1));
                if (mc.find()) return "fabric:minecraft " + mc.group(1);
            }
        }
        String neo = readResource("/META-INF/neoforge.mods.toml");
        if (neo != null) {
            Matcher blocks = Pattern.compile(
                    "(?s)\\[\\[dependencies\\.\"nekojs\"\\]\\](.*?)(?=\\[\\[|\\z)").matcher(neo);
            while (blocks.find()) {
                String block = blocks.group(1);
                if (block.contains("modId = \"minecraft\"")) {
                    Matcher range = Pattern.compile("versionRange\\s*=\\s*\"([^\"]+)\"").matcher(block);
                    if (range.find()) return "neoforge:minecraft " + range.group(1);
                }
            }
        }
        return null;
    }

    private static String readResource(String path) {
        try (InputStream in = PlatformSpecContractGateTest.class.getResourceAsStream(path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            return null;
        }
    }

    private static Class<?> loadQuiet(String name) {
        try {
            return Class.forName(name, false, PlatformSpecContractGateTest.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError error) {
            return null;
        }
    }

    // ---- Spec discovery ----

    private static List<Class<?>> specs() throws Exception {
        List<Class<?>> result = new ArrayList<>();
        for (String simple : classNamesInPackage(SPEC_PACKAGE)) {
            Class<?> type = loadQuiet(SPEC_PACKAGE + "." + simple);
            if (type == null || !type.isInterface()) continue;
            if (type.getAnnotation(PlatformAvailability.class) == null) continue;
            result.add(type);
        }
        result.sort((a, b) -> a.getName().compareTo(b.getName()));
        return result;
    }

    private static final Map<String, List<String>> PACKAGE_CACHE = new java.util.HashMap<>();

    /// Lists the members of a package by scanning the test runtime classpath directly, which covers
    /// both jar and directory forms. It does not rely on `ClassLoader` directory enumeration,
    /// because the `:common` artifact may be a jar.
    private static List<String> classNamesInPackage(String packagePath) throws Exception {
        List<String> cached = PACKAGE_CACHE.get(packagePath);
        if (cached != null) return cached;
        String relative = packagePath.replace('.', '/') + "/";
        List<String> names = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            if (entry.isBlank()) continue;
            java.io.File path = new java.io.File(entry);
            if (!path.exists()) continue;
            if (path.isDirectory()) {
                java.io.File dir = new java.io.File(path, relative);
                if (!dir.isDirectory()) continue;
                java.io.File[] files = dir.listFiles();
                if (files == null) continue;
                for (java.io.File file : files) {
                    if (file.getName().endsWith(".class")) {
                        names.add(file.getName().replace(".class", ""));
                    }
                }
            } else if (entry.endsWith(".jar")) {
                try (java.util.jar.JarFile jar = new java.util.jar.JarFile(path)) {
                    var entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        String name = entries.nextElement().getName();
                        if (!name.startsWith(relative) || !name.endsWith(".class")) continue;
                        String rest = name.substring(relative.length());
                        if (rest.contains("/")) continue;
                        names.add(rest.replace(".class", ""));
                    }
                }
            }
        }
        names.sort(String::compareTo);
        assertTrue(!names.isEmpty(), "Could not locate compiled outputs for " + packagePath
                + " — test classpath is incomplete");
        PACKAGE_CACHE.put(packagePath, names);
        return names;
    }

    /// Platform implementation side: the interfaces under `api.inject.*` that directly extend the spec.
    private static Class<?> implementor(Class<?> spec) throws Exception {
        for (String simple : classNamesInPackage(IMPL_PACKAGE)) {
            Class<?> type = loadQuiet(IMPL_PACKAGE + "." + simple);
            if (type == null || !type.isInterface()) continue;
            for (Class<?> parent : type.getInterfaces()) {
                if (parent.getName().equals(spec.getName())) return type;
            }
        }
        return null;
    }

    /// Covered means the implementation side **declares** a method with the same signature itself,
    /// rather than inheriting the spec's sentinel default.
    private static boolean declares(Class<?> impl, Method specMethod) {
        for (Method candidate : impl.getDeclaredMethods()) {
            if (!candidate.getName().equals(specMethod.getName())) continue;
            if (candidate.isBridge() || candidate.isSynthetic()) continue;
            if (candidate.getParameterCount() != specMethod.getParameterCount()) continue;
            boolean same = true;
            for (int i = 0; i < candidate.getParameterCount(); i++) {
                if (!candidate.getParameterTypes()[i].getName()
                        .equals(specMethod.getParameterTypes()[i].getName())) {
                    same = false;
                    break;
                }
            }
            if (same) return true;
        }
        return false;
    }

    // ---- Read-only baselines ----

    private static String readFixture(String path) throws IOException {
        try (InputStream stream = PlatformSpecContractGateTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, "Missing read-only baseline " + path
                    + "; record the reviewed rows from build/nekojs-gates/spec-coverage-<node>.json instead of loosening assertions");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String normalize(String value) {
        return String.join("\n", value.lines().map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#")).sorted().toList());
    }
}
