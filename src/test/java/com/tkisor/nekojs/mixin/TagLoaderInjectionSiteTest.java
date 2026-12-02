package com.tkisor.nekojs.mixin;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagLoader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Source-trace and runtime-shape coverage for 26.x [TagLoaderMixin]:
/// verifies that both `loadPendingTags` (frozen registries) and `loadTagsForRegistry`
/// (writable/datapack registries) capture the registry key before `TagLoader#load`,
/// and that both modern Mixin manifests register `TagLoaderMixin`.
class TagLoaderInjectionSiteTest {

    @Test
    void modernTagLoaderMixinCoversBothLoadPendingTagsAndLoadTagsForRegistry() {
        String source = read("src/main/java/com/tkisor/nekojs/mixin/TagLoaderMixin.java");
        assertTrue(source.contains("@Mixin(TagLoader.class)"),
                "TagLoaderMixin must target TagLoader");
        assertTrue(source.contains(
                        "loadPendingTags(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/core/Registry;)Ljava/util/Optional;"),
                "TagLoaderMixin must capture registry keys from TagLoader.loadPendingTags");
        assertTrue(source.contains(
                        "loadTagsForRegistry(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/tags/TagLoader$ElementLookup;)Ljava/util/Map;"),
                "TagLoaderMixin must capture registry keys from TagLoader.loadTagsForRegistry");
        assertTrue(source.contains("@Inject(method = \"build\", at = @At(\"HEAD\"))"),
                "TagLoaderMixin must dispatch tag events at TagLoader.build HEAD");

        assertTrue(read("src/main/resources-modern/nekojs.mixins.json").contains("\"TagLoaderMixin\""),
                "modern NeoForge mixin manifest must register TagLoaderMixin");
        assertTrue(read("src/fabric/resources/nekojs-fabric-shared.mixins.json").contains("\"TagLoaderMixin\""),
                "shared Fabric mixin manifest must register TagLoaderMixin");
    }

    @Test
    void modernNodesExposeBothStaticTagLoaderEntrypoints() throws NoSuchMethodException {
        boolean hasLoadPendingTags = Arrays.stream(TagLoader.class.getDeclaredMethods())
                .anyMatch(method -> method.getName().equals("loadPendingTags"));
        if (!hasLoadPendingTags) {
            // 1.21.1 uses TagManagerMixin + the 1.21.1 TagLoaderMixin override.
            return;
        }

        Method loadPending = TagLoader.class.getDeclaredMethod(
                "loadPendingTags", ResourceManager.class, Registry.class);
        assertTrue(Modifier.isStatic(loadPending.getModifiers()),
                "TagLoader.loadPendingTags must be static");
        assertEquals(Optional.class, loadPending.getReturnType(),
                "TagLoader.loadPendingTags must return Optional");

        Method loadForRegistry = Arrays.stream(TagLoader.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("loadTagsForRegistry")
                        && method.getParameterCount() == 3)
                .findFirst()
                .orElse(null);
        assertNotNull(loadForRegistry,
                "TagLoader must expose the 3-arg loadTagsForRegistry(ResourceManager, ResourceKey, ElementLookup)");
        assertTrue(Modifier.isStatic(loadForRegistry.getModifiers()),
                "TagLoader.loadTagsForRegistry must be static");
        assertEquals(ResourceManager.class, loadForRegistry.getParameterTypes()[0]);
        assertEquals(ResourceKey.class, loadForRegistry.getParameterTypes()[1]);
        assertEquals("net.minecraft.tags.TagLoader$ElementLookup",
                loadForRegistry.getParameterTypes()[2].getName());
        assertEquals(Map.class, loadForRegistry.getReturnType(),
                "TagLoader.loadTagsForRegistry must return Map");
    }

    private static String read(String relative) {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(dir.resolve("src"))) {
                break;
            }
            dir = dir.getParent();
        }
        assertNotNull(dir, "cannot locate repo root from " + Path.of("").toAbsolutePath());
        try {
            return Files.readString(dir.resolve(relative), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + relative, e);
        }
    }
}
