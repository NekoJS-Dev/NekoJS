package com.tkisor.nekojs.api.inject;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/// Source-only check: a joining entity may not yet be indexed by ID.
/// [EntityPDataStore#getPDataTag] and [EntityPDataStore#setPDataTag] must reach
/// [EntityPDataStore.Access] implementations that use the entity reference directly.
class PDataJoinWindowResolutionTraceTest {

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(dir.resolve("src"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("cannot locate repo root from " + Path.of("").toAbsolutePath());
    }

    private static String read(String relative) {
        Path path = repoRoot().resolve(relative);
        try {
            return Files.readString(path);
        } catch (Exception e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int index = 0;
        while ((index = haystack.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    @Test
    void bridgeExposesEntityReferenceOverloadsAndScriptEntriesPreferThem() {
        String bridge = read("src/main/java/com/tkisor/nekojs/api/inject/EntityPDataStore.java");
        assertTrue(bridge.contains("default CompoundTag get(Entity entity, String key)"),
                "Access must declare the entity-reference get overload (default delegates to id face)");
        assertTrue(bridge.contains("default void set(Entity entity, String key, CompoundTag tag)"),
                "Access must declare the entity-reference set overload (default delegates to id face)");
        assertTrue(bridge.contains("return current.get(entity, key);"),
                "getPDataTag must route through the entity-reference face, not entity.getId()");
        assertTrue(bridge.contains("current.set(entity, key, tag);"),
                "setPDataTag must route through the entity-reference face, not entity.getId()");

        String extension = read("src/main/java/com/tkisor/nekojs/api/inject/EntityExtension.java");
        assertTrue(extension.contains("EntityPDataStore.getPDataTag(self(), NEKO_PDATA_KEY)"),
                "the script-facing pdata getter must go through EntityPDataStore.getPDataTag");
        assertTrue(extension.contains("EntityPDataStore.setPDataTag(self(), NEKO_PDATA_KEY"),
                "the script-facing pdata setter must go through EntityPDataStore.setPDataTag");
    }

    @Test
    void neoforgeInstallOverridesEntityFaceWithDirectContainerDereference() {
        String mod = read("src/main/java/com/tkisor/nekojs/NekoJSMod.java");

        assertTrue(mod.contains("public net.minecraft.nbt.CompoundTag get(net.minecraft.world.entity.Entity entity, String key)"),
                "NeoForge install must override the entity-reference get face");
        assertTrue(mod.contains("public void set(net.minecraft.world.entity.Entity entity, String key, net.minecraft.nbt.CompoundTag tag)"),
                "NeoForge install must override the entity-reference set face");
        assertTrue(mod.contains("entity.getPersistentData().getCompound(key)"),
                "entity-reference get must dereference Entity#getPersistentData() directly");
        assertTrue(mod.contains("var container = entity.getPersistentData();"),
                "entity-reference set must dereference Entity#getPersistentData() directly");

        // Only the ID-based getter and setter need a reverse lookup.
        assertTrue(countOccurrences(mod, "pdataContainer(entityId)") == 2,
                "reverse lookup must stay confined to the id-keyed face (exactly the id get/set call sites)");
    }

    @Test
    void fabricInstallOverridesEntityFaceWithDirectDuckDereference() {
        String sync = read("src/fabric/java/com/tkisor/nekojs/fabric/FabricPDataSync.java");

        assertTrue(sync.contains("public CompoundTag get(Entity entity, String key)"),
                "fabric install must override the entity-reference get face");
        assertTrue(sync.contains("public void set(Entity entity, String key, CompoundTag tag)"),
                "fabric install must override the entity-reference set face");
        assertTrue(countOccurrences(sync, "((NekoEntityPData) entity).neko$getPDataRoot()") >= 4,
                "both faces must dereference the mixin duck root directly (id face 2 + entity face 2)");

        assertTrue(countOccurrences(sync, "findEntity(entityId)") == 2,
                "reverse lookup must stay confined to the id-keyed face");
    }

    @Test
    void bothLoaderFacesKeepCopySemanticsAndEmptyTagRemoval() {
        try (Stream<Path> files = Stream.of(
                Path.of("src/main/java/com/tkisor/nekojs/NekoJSMod.java"),
                Path.of("src/fabric/java/com/tkisor/nekojs/fabric/FabricPDataSync.java"))) {
            for (Path relative : files.toList()) {
                String source = read(relative.toString().replace('\\', '/'));
                assertTrue(source.contains("if (tag.isEmpty())"),
                        relative + " must keep the empty-tag-removes-key semantics");
                assertTrue(source.contains("tag.copy()"),
                        relative + " must keep the defensive copy on write");
            }
        }
    }
}
