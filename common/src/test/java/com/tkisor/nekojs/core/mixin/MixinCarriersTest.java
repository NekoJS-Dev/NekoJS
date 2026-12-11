package com.tkisor.nekojs.core.mixin;

import com.google.gson.Gson;
import com.tkisor.nekojs.platform.IPlatform;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.jar.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class MixinCarriersTest {
    @TempDir Path root;
    private static final MixinPlan.Profile PROFILE = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
    private static MixinPlan plan(String hash) {
        return new MixinPlan(MixinPlan.ABI, PROFILE, hash.repeat(64), List.of(
                new MixinPlan.Hook("demo:health", "demo.Target", "health", "()F", "INJECT", "RETURN", "", "", "", -1, -1, "", "", false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY)));
    }
    private URI write(MixinPlan plan, String name) throws Exception {
        Path file = root.resolve(name); Files.writeString(file, new Gson().toJson(plan)); return file.toUri();
    }
    private static String owner(MixinPlan plan) { return "nekojs_mixins_" + plan.hash().substring(0, 16); }
    private static IPlatform platform(boolean development, String minecraft, Map<String, URI> admitted) {
        return (IPlatform) Proxy.newProxyInstance(IPlatform.class.getClassLoader(), new Class<?>[]{IPlatform.class}, (proxy, method, args) -> switch (method.getName()) {
            case "isDevelopment" -> development;
            case "isMixinJsEnabled" -> true;
            case "isClient" -> true;
            case "getMcVersion" -> minecraft;
            case "getLoaderId" -> "neoforge";
            case "getLoaderVersion" -> "26.1.2.71";
            case "visitLoadedMixinPlans" -> {
                @SuppressWarnings("unchecked") var visitor = (BiConsumer<String, URI>) args[0];
                admitted.forEach(visitor); yield null;
            }
            default -> throw new AssertionError("Unexpected platform access: " + method.getName());
        });
    }
    @Test void disabledFeatureDoesNotInspectInstalledCarriersOrProfile() {
        IPlatform disabled = (IPlatform) Proxy.newProxyInstance(IPlatform.class.getClassLoader(),
                new Class<?>[]{IPlatform.class}, (proxy, method, args) -> {
                    if (method.getName().equals("isMixinJsEnabled")) return false;
                    throw new AssertionError("Disabled MixinJS must not inspect platform metadata: " + method.getName());
                });
        assertTrue(MixinCarriers.discover(disabled).isEmpty());
    }

    @Test void onlyAdmittedExactDevelopmentPlansBecomeVisible() throws Exception {
        var plan = plan("a"); URI uri = write(plan, "admitted.json"); var admitted = Map.of(owner(plan), uri);
        assertEquals(List.of(plan), MixinCarriers.discover(platform(true, "26.1.2", admitted)));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(platform(false, "26.1.2", admitted)));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(platform(true, "26.2.0", admitted)));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(platform(true, "26.1.2", Map.of("unrelated", uri))));
        assertTrue(MixinCarriers.discover(platform(false, "26.1.2", Map.of())).isEmpty(), "A pending file is not a loader admission");
        var other = plan("b"); URI duplicate = write(other, "duplicate.json");
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(platform(true, "26.1.2", Map.of(owner(plan), uri, owner(other), duplicate))));
    }
    @Test void archiveDiscoveryClosesOnlyItsOwnFilesystem() throws Exception {
        var plan = plan("c"); Path jar = root.resolve("carrier.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("META-INF/nekojs/mixin-plan.json"));
            output.write(new Gson().toJson(plan).getBytes(StandardCharsets.UTF_8)); output.closeEntry();
        }
        URI filesystem = URI.create("jar:" + jar.toUri());
        URI uri = URI.create(filesystem + "!/META-INF/nekojs/mixin-plan.json");
        var platform = platform(true, "26.1.2", Map.of(owner(plan), uri));
        assertEquals(List.of(plan), MixinCarriers.discover(platform));
        assertThrows(FileSystemNotFoundException.class, () -> FileSystems.getFileSystem(filesystem));
        try (var borrowed = FileSystems.newFileSystem(filesystem, Map.of())) {
            assertEquals(List.of(plan), MixinCarriers.discover(platform)); assertTrue(borrowed.isOpen());
        }
    }

    @Test void readAdmittedForPreparationSkipsLegacyAbi1And2WhileDiscoverRejectsThem() throws Exception {
        String hash1 = "1".repeat(64);
        String hash2 = "2".repeat(64);
        String legacyAbi1 = """
                {
                  "abi": 1,
                  "profile": {"minecraft": "26.1.2", "loader": "neoforge", "loaderVersion": "26.1.2.71", "namespace": "runtime", "side": "client"},
                  "hash": "%s",
                  "hooks": [{"id": "demo:legacy1", "target": "demo.Target", "method": "health", "descriptor": "()F", "kind": "INJECT", "at": "RETURN"}]
                }
                """.formatted(hash1);
        String legacyAbi2 = """
                {
                  "abi": 2,
                  "profile": {"minecraft": "26.1.2", "loader": "neoforge", "loaderVersion": "26.1.2.71", "namespace": "runtime", "side": "client"},
                  "hash": "%s",
                  "hooks": [{"id": "demo:legacy2", "target": "demo.Target", "method": "health", "descriptor": "()F", "kind": "INJECT", "at": "RETURN"}]
                }
                """.formatted(hash2);
        Path file1 = root.resolve("legacy-abi1.json");
        Path file2 = root.resolve("legacy-abi2.json");
        Files.writeString(file1, legacyAbi1);
        Files.writeString(file2, legacyAbi2);

        String owner1 = "nekojs_mixins_" + hash1.substring(0, 16);
        String owner2 = "nekojs_mixins_" + hash2.substring(0, 16);
        var abi1Platform = platform(true, "26.1.2", Map.of(owner1, file1.toUri()));
        var abi2Platform = platform(true, "26.1.2", Map.of(owner2, file2.toUri()));

        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(abi1Platform));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(abi2Platform));
        assertTrue(MixinCarriers.readAdmittedForPreparation(abi1Platform).isEmpty());
        assertTrue(MixinCarriers.readAdmittedForPreparation(abi2Platform).isEmpty());

        var current = plan("d");
        URI currentUri = write(current, "current.json");
        var mixed = platform(true, "26.1.2", Map.of(owner1, file1.toUri(), owner(current), currentUri));
        assertEquals(List.of(current), MixinCarriers.readAdmittedForPreparation(mixed));

        var wrongOwner = platform(true, "26.1.2", Map.of("unrelated_mod", file1.toUri()));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.readAdmittedForPreparation(wrongOwner));
    }

    @Test void concurrentArchiveDiscoveryDoesNotRaceOnZipFileSystem() throws Exception {
        var plan = plan("e");
        Path jar = root.resolve("concurrent carrier.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("META-INF/nekojs/mixin-plan.json"));
            output.write(new Gson().toJson(plan).getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        URI filesystem = URI.create("jar:" + jar.toUri());
        URI uri = URI.create(filesystem + "!/META-INF/nekojs/mixin-plan.json");
        var platform = platform(true, "26.1.2", Map.of(owner(plan), uri));

        int threads = 8;
        int iterations = 30;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(interrupted);
                    }
                    for (int i = 0; i < iterations; i++) {
                        assertEquals(List.of(plan), MixinCarriers.discover(platform));
                    }
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (var future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThrows(FileSystemNotFoundException.class, () -> FileSystems.getFileSystem(filesystem));
    }

    @Test void readAdmittedForPreparationSkipsLegacyFormat4CarrierWithInvalidHook() throws Exception {
        String hash = "4".repeat(64);
        String owner = "nekojs_mixins_" + hash.substring(0, 16);
        String invalidHookPlan = """
                {
                  "abi": 3,
                  "profile": {"minecraft": "26.1.2", "loader": "neoforge", "loaderVersion": "26.1.2.71", "namespace": "runtime", "side": "client"},
                  "hash": "%s",
                  "hooks": [{
                    "id": "demo:legacy-ctor-const",
                    "target": "demo.Target",
                    "method": "<init>",
                    "descriptor": "()V",
                    "kind": "MODIFY_CONSTANT",
                    "at": "CONSTANT",
                    "invokeTarget": "",
                    "shift": "",
                    "fieldOpcode": "",
                    "ordinal": -1,
                    "argIndex": -1,
                    "constantType": "I",
                    "constantValue": "1",
                    "invokeStatic": false,
                    "invokeInterface": false,
                    "cancellable": false,
                    "scriptType": "SERVER",
                    "thread": "SERVER_MAIN",
                    "require": 1,
                    "staticMethod": false,
                    "priority": 1000
                  }]
                }
                """.formatted(hash);

        Path managedJar = root.resolve("legacy-f4-managed.jar");
        var managedManifest = new Manifest();
        var managedAttrs = managedManifest.getMainAttributes();
        managedAttrs.putValue("Manifest-Version", "1.0");
        managedAttrs.putValue("NekoJS-Mixin-Format", "4");
        managedAttrs.putValue("NekoJS-Mixin-Owner", owner);
        managedAttrs.putValue("NekoJS-Mixin-Managed", hash);
        try (var output = new JarOutputStream(Files.newOutputStream(managedJar), managedManifest)) {
            output.putNextEntry(new JarEntry("META-INF/nekojs/mixin-plan.json"));
            output.write(invalidHookPlan.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        URI managedUri = URI.create("jar:" + managedJar.toUri() + "!/META-INF/nekojs/mixin-plan.json");

        var managedPlatform = platform(true, "26.1.2", Map.of(owner, managedUri));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(managedPlatform));
        assertTrue(MixinCarriers.readAdmittedForPreparation(managedPlatform).isEmpty());

        var wrongOwnerPlatform = platform(true, "26.1.2", Map.of("unrelated_mod", managedUri));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.readAdmittedForPreparation(wrongOwnerPlatform));

        Path manualJar = root.resolve("legacy-f4-manual.jar");
        var manualManifest = new Manifest();
        var manualAttrs = manualManifest.getMainAttributes();
        manualAttrs.putValue("Manifest-Version", "1.0");
        manualAttrs.putValue("NekoJS-Mixin-Format", "4");
        manualAttrs.putValue("NekoJS-Mixin-Owner", owner);
        try (var output = new JarOutputStream(Files.newOutputStream(manualJar), manualManifest)) {
            output.putNextEntry(new JarEntry("META-INF/nekojs/mixin-plan.json"));
            output.write(invalidHookPlan.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        URI manualUri = URI.create("jar:" + manualJar.toUri() + "!/META-INF/nekojs/mixin-plan.json");
        var manualPlatform = platform(true, "26.1.2", Map.of(owner, manualUri));
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.readAdmittedForPreparation(manualPlatform));
    }

    @Test void validateRejectsOverlappingReplacementHooksAcrossDistinctCarriers() throws Exception {
        var redirect1 = new MixinPlan(MixinPlan.ABI, PROFILE, "6".repeat(64), List.of(
                new MixinPlan.Hook("demo:redir-a", "demo.Target", "health", "()F", "REDIRECT", "INVOKE",
                        "Ldemo/Helper;scale(F)F", "", "", -1, -1, "", "", true, false, false,
                        "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY)));
        var redirect2 = new MixinPlan(MixinPlan.ABI, PROFILE, "7".repeat(64), List.of(
                new MixinPlan.Hook("demo:redir-b", "demo.Target", "health", "()F", "REDIRECT", "INVOKE",
                        "Ldemo/Helper;scale(F)F", "", "", 0, -1, "", "", true, false, false,
                        "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY)));

        var devPlatform = platform(true, "26.1.2", Map.of());
        var redirectError = assertThrows(IllegalArgumentException.class,
                () -> MixinCarriers.validate(devPlatform, List.of(redirect1, redirect2)));
        assertTrue(redirectError.getMessage().contains("Overlapping REDIRECT"));

        URI redirUri1 = write(redirect1, "redir1.json");
        URI redirUri2 = write(redirect2, "redir2.json");
        assertThrows(IllegalArgumentException.class, () -> MixinCarriers.discover(
                platform(true, "26.1.2", Map.of(owner(redirect1), redirUri1, owner(redirect2), redirUri2))));

        var const1 = new MixinPlan(MixinPlan.ABI, PROFILE, "8".repeat(64), List.of(
                new MixinPlan.Hook("demo:const-a", "demo.Target", "health", "()F", "MODIFY_CONSTANT", "CONSTANT",
                        "", "", "", -1, -1, "F", "1.0", false, false, false,
                        "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY)));
        var const2 = new MixinPlan(MixinPlan.ABI, PROFILE, "9".repeat(64), List.of(
                new MixinPlan.Hook("demo:const-b", "demo.Target", "health", "()F", "MODIFY_CONSTANT", "CONSTANT",
                        "", "", "", 0, -1, "F", "1.0", false, false, false,
                        "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY)));
        var constError = assertThrows(IllegalArgumentException.class,
                () -> MixinCarriers.validate(devPlatform, List.of(const1, const2)));
        assertTrue(constError.getMessage().contains("Overlapping MODIFY_CONSTANT"));

        var nonOverlappingConst = new MixinPlan(MixinPlan.ABI, PROFILE, "f".repeat(64), List.of(
                new MixinPlan.Hook("demo:const-c", "demo.Target", "health", "()F", "MODIFY_CONSTANT", "CONSTANT",
                        "", "", "", -1, -1, "F", "2.0", false, false, false,
                        "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY)));
        assertDoesNotThrow(() -> MixinCarriers.validate(devPlatform, List.of(const1, nonOverlappingConst)));
    }
}
