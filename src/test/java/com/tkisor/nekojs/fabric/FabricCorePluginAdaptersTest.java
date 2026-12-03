//? if fabric {
/*package com.tkisor.nekojs.fabric;

import com.google.gson.JsonObject;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;
import com.tkisor.nekojs.core.JsonObjectAdapter;
import com.tkisor.nekojs.js.type_adapter.CodecAdapter;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.level.material.Fluid;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies vanilla type adapters registered by `FabricCorePlugin` (`JsonObject`, `Fireworks`, and
/// auto-scanned vanilla registry holders).
class FabricCorePluginAdaptersTest {

    @Test
    void registersJsonObjectAndFireworksAdapters() {
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        new FabricCorePlugin().registerAdapters(registry);

        JSTypeAdapter<?> jsonAdapter = registry.view().stream()
                .filter(adapter -> adapter.getTargetClass() == JsonObject.class)
                .findFirst()
                .orElse(null);
        assertNotNull(jsonAdapter, "FabricCorePlugin must register JsonObjectAdapter");
        assertInstanceOf(JsonObjectAdapter.class, jsonAdapter);

        JSTypeAdapter<?> fireworksAdapter = registry.view().stream()
                .filter(adapter -> adapter.getTargetClass() == Fireworks.class)
                .findFirst()
                .orElse(null);
        assertNotNull(fireworksAdapter, "FabricCorePlugin must register Fireworks codec adapter");
        assertInstanceOf(CodecAdapter.class, fireworksAdapter);
    }

    @Test
    void passesBuiltInRegistriesAndRegistriesHoldersToAutoScanner() throws Exception {
        String source = readRepoFile("src/fabric/java/com/tkisor/nekojs/fabric/FabricCorePlugin.java");
        assertTrue(source.contains("List.of(BuiltInRegistries.class, Registries.class)"),
                "FabricCorePlugin must scan both BuiltInRegistries.class and Registries.class");
    }

    @Test
    void installsAutoAdaptersWhenVanillaRegistriesAreAvailable() {
        Assumptions.assumeTrue(VanillaRegistryProbe.available(),
                "needs vanilla registry bootstrap to verify auto-scanned adapters");
        JSTypeAdapterRegistry.Impl registry = new JSTypeAdapterRegistry.Impl();
        new FabricCorePlugin().registerAdapters(registry);

        long fluidAdapters = registry.view().stream()
                .filter(adapter -> adapter.getTargetClass() == Fluid.class)
                .count();
        assertEquals(1, fluidAdapters, "vanilla Fluid auto-adapter must be registered once");
    }

    private static String readRepoFile(String relativePath) throws Exception {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null) {
            if (Files.isRegularFile(directory.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(directory.resolve("src"))) {
                return Files.readString(directory.resolve(relativePath), StandardCharsets.UTF_8);
            }
            directory = directory.getParent();
        }
        throw new IllegalStateException("cannot locate repository root from " + Path.of("").toAbsolutePath());
    }
}
*///?}
