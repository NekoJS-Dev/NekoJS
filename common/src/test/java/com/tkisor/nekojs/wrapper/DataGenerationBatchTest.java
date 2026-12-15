package com.tkisor.nekojs.wrapper;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.tkisor.nekojs.wrapper.GeneratorTestFiles.deleteRecursively;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks staging, validation, and [DataGenerationBatch.PublishResult] for non-asset
/// data. Failed batches must retain the previous output and protect user files.
class DataGenerationBatchTest {

    private static Path base;
    private Path activeRoot;
    private Path stateDir;

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
        base = Platform.getGameDir().resolve("nekojs").resolve("test-datagen-" + System.nanoTime());
    }

    @AfterAll
    static void cleanupBase() throws IOException {
        deleteRecursively(base);
    }

    @BeforeEach
    void setUp() throws IOException {
        activeRoot = Files.createDirectories(base.resolve("active-" + System.nanoTime()));
        stateDir = activeRoot.getParent().resolve(DataGenerationBatch.STATE_DIR_NAME);
        deleteRecursively(stateDir);
    }

    @AfterEach
    void tearDown() throws IOException {
        deleteRecursively(stateDir);
    }

    @Test
    void writesStageIntoCandidateThenPublishAtomicallyAndReadsBack() throws Exception {
        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        DataGeneratorJS generator = batch.generator();

        generator.json("minecraft/loot_tables/blocks/stone.json", "{\"type\":\"minecraft:block\"}");
        generator.text("nekojs/readme.txt", "hello");

        // Before publish: candidate area holds the writes, the active pack root stays untouched.
        assertTrue(Files.isRegularFile(batch.stateCandidate().resolve("minecraft/loot_tables/blocks/stone.json")),
                "writes during collection must land in the candidate area, not the active root");
        assertFalse(Files.exists(activeRoot.resolve("minecraft")),
                "active pack root must not be touched before publish");
        // Read-back during collection goes through the same generator path (candidate root).
        assertEquals("minecraft:block", generator.getJson("minecraft/loot_tables/blocks/stone.json")
                .getAsJsonObject().get("type").getAsString());

        DataGenerationBatch.PublishResult result = batch.publish();

        assertTrue(result.published().contains("minecraft/loot_tables/blocks/stone.json"));
        assertEquals("{\"type\":\"minecraft:block\"}",
                Files.readString(activeRoot.resolve("minecraft/loot_tables/blocks/stone.json")));
        assertEquals("hello", Files.readString(activeRoot.resolve("nekojs/readme.txt")));
        assertFalse(Files.exists(batch.stateCandidate()), "candidate area must be removed after publish");
        // Read-back after publish still resolves through the same generator (sealed to the active root).
        assertEquals("minecraft:block", generator.getJson("minecraft/loot_tables/blocks/stone.json")
                .getAsJsonObject().get("type").getAsString());
        assertEquals("", result.owners().get("nekojs/readme.txt"),
                "writes without a contributor label are attributed to the empty owner");
    }

    @Test
    void duplicateKeyPolicyIsLastContributorWinsAndCrossOverwritesAreRecorded() throws Exception {
        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        DataGeneratorJS generator = batch.generator();

        batch.setContributor("plugin:com.example.PluginA");
        generator.json("shared/dupe.json", "{\"v\":1}");
        batch.setContributor("script");
        generator.json("shared/dupe.json", "{\"v\":2}");
        batch.setContributor(null);

        DataGenerationBatch.PublishResult result = batch.publish();

        assertEquals("{\"v\":2}", Files.readString(activeRoot.resolve("shared/dupe.json")),
                "within one batch the last contributor wins (script may override plugin output)");
        assertEquals("script", result.owners().get("shared/dupe.json"));
        assertEquals(1, result.overwriteTrace().size());
        assertTrue(result.overwriteTrace().get(0).contains("plugin:com.example.PluginA"),
                "overwrite trace must name the previous owner: " + result.overwriteTrace());
        assertTrue(result.overwriteTrace().get(0).contains("script"));
    }

    @Test
    void failedWritesDoNotChangeOwnershipOrLeaveTemporaryFiles() throws Exception {
        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        batch.setContributor("first");
        batch.generator().text("note.txt", "initial");
        batch.generator().text("note.txt", "updated");
        batch.setContributor("second");
        assertThrows(IllegalStateException.class, () -> batch.generator().text("note.txt", "\uD800"));

        DataGenerationBatch.PublishResult result = batch.publish();

        assertEquals(List.of("note.txt"), result.published());
        assertEquals("updated", Files.readString(activeRoot.resolve("note.txt")));
        assertEquals("first", result.owners().get("note.txt"));
        assertEquals(List.of("note.txt (first rewrite)"), result.overwriteTrace());
    }

    @Test
    void publishedHashesKeepLeadingZeroesAndLowercaseHex() throws Exception {
        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        batch.generator().text("note.txt", "value651");
        batch.publish();

        Path manifest = stateDir.resolve("after_mods/manifest.json");
        var file = JsonParser.parseString(Files.readString(manifest)).getAsJsonObject()
                .getAsJsonArray("files").get(0).getAsJsonObject();
        assertEquals("00b8778acff1e34cbb14d74935d731801efc317d6cce2823002ee162bfb799e4",
                file.get("sha256").getAsString());
    }

    @Test
    void invalidJsonCandidateFailsValidationAndRetainsPreviousActiveData() throws Exception {
        DataGenerationBatch first = DataGenerationBatch.open(activeRoot, "after_mods");
        first.generator().json("gen/keep.json", "{\"kept\":true}");
        first.publish();

        DataGenerationBatch second = DataGenerationBatch.open(activeRoot, "after_mods");
        second.generator().json("gen/new.json", "{\"ok\":true}");
        // A file appears in the candidate area outside DataGeneratorJS (bad hand-written JSON).
        Files.createDirectories(second.stateCandidate().resolve("gen"));
        Files.writeString(second.stateCandidate().resolve("gen/broken.json"), "{not json",
                StandardCharsets.UTF_8);

        IllegalStateException error = assertThrows(IllegalStateException.class, second::publish);

        assertTrue(error.getMessage().contains("validation failed"), error.getMessage());
        assertTrue(error.getMessage().contains("gen/broken.json"), error.getMessage());
        assertEquals("{\"kept\":true}", Files.readString(activeRoot.resolve("gen/keep.json")),
                "previous active data must be retained on validation failure");
        assertFalse(Files.exists(activeRoot.resolve("gen/new.json")),
                "no partial publish may happen when validation fails");
        assertFalse(Files.exists(activeRoot.resolve("gen/broken.json")));
    }

    @Test
    void duplicateJsonObjectKeysFailValidationInsteadOfSilentlyLastWinning() throws Exception {
        DataGenerationBatch first = DataGenerationBatch.open(activeRoot, "after_mods");
        first.generator().json("gen/keep.json", "{\"kept\":true}");
        first.publish();

        DataGenerationBatch second = DataGenerationBatch.open(activeRoot, "after_mods");
        // Gson's plain parser accepts this file with last-wins semantics; the batch must
        // reject it — two contributors writing the same key in one file must be a failure.
        second.generator().json("gen/dup.json", "{\"result\":{\"a\":1,\"a\":2}}");

        IllegalStateException error = assertThrows(IllegalStateException.class, second::publish);

        assertTrue(error.getMessage().contains("validation failed"), error.getMessage());
        assertTrue(error.getMessage().contains("gen/dup.json"), error.getMessage());
        assertTrue(error.getMessage().contains("duplicate object key 'a'"), error.getMessage());
        assertEquals("{\"kept\":true}", Files.readString(activeRoot.resolve("gen/keep.json")),
                "previous active data must be retained on validation failure");
    }

    @Test
    void midPublishFailureRollsBackEverythingAndRetainsOldActive() throws Exception {
        // Seed the active root with generator-owned files via one successful batch.
        DataGenerationBatch seed = DataGenerationBatch.open(activeRoot, "after_mods");
        seed.setContributor("plugin:com.example.Seed");
        seed.generator().json("gen/first.json", "{\"first\":\"old\"}");
        seed.generator().json("gen/second.json", "{\"second\":\"old\"}");
        seed.publish();

        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        batch.setContributor("script");
        batch.generator().json("gen/first.json", "{\"first\":\"new\"}");
        batch.generator().json("gen/second.json", "{\"second\":\"new\"}");
        batch.generator().json("gen/third.json", "{\"third\":\"new\"}");
        // Fail the publish when the second file is about to be replaced.
        batch.setMoveFailureForTest(target -> target.getFileName().toString().equals("second.json"));

        IllegalStateException error = assertThrows(IllegalStateException.class, batch::publish);

        assertTrue(error.getMessage().contains("rolled back"), error.getMessage());
        // Rollback: both replaced files restored to their previous content, third never landed.
        assertEquals("{\"first\":\"old\"}", Files.readString(activeRoot.resolve("gen/first.json")));
        assertEquals("{\"second\":\"old\"}", Files.readString(activeRoot.resolve("gen/second.json")));
        assertFalse(Files.exists(activeRoot.resolve("gen/third.json")));
        // The first file's candidate copy was restored by the rollback so nothing is lost.
        assertEquals("{\"first\":\"new\"}",
                Files.readString(batch.stateCandidate().resolve("gen/first.json")));
    }

    @Test
    void manifestFailureRestoresFilesAndOwnershipAndAllowsRetry() throws Exception {
        DataGenerationBatch seed = DataGenerationBatch.open(activeRoot, "after_mods");
        seed.generator().text("owned.txt", "old");
        seed.generator().text("edited.txt", "generated");
        seed.publish();
        Files.writeString(activeRoot.resolve("edited.txt"), "manual");
        Path manifest = stateDir.resolve("after_mods/manifest.json");
        String oldManifest = Files.readString(manifest);

        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        batch.generator().text("owned.txt", "updated");
        batch.generator().text("added.txt", "new");
        batch.generator().text("edited.txt", "do not install");
        batch.setMoveFailureForTest(manifest::equals);

        IllegalStateException failure = assertThrows(IllegalStateException.class, batch::publish);
        assertTrue(failure.getMessage().contains("rolled back"), failure.getMessage());
        assertEquals(oldManifest, Files.readString(manifest));
        assertEquals("old", Files.readString(activeRoot.resolve("owned.txt")));
        assertFalse(Files.exists(activeRoot.resolve("added.txt")));
        assertEquals("manual", Files.readString(activeRoot.resolve("edited.txt")));
        assertEquals("updated", Files.readString(batch.stateCandidate().resolve("owned.txt")));
        assertEquals("new", Files.readString(batch.stateCandidate().resolve("added.txt")));

        batch.setMoveFailureForTest(null);
        DataGenerationBatch.PublishResult retry = batch.publish();
        assertEquals(List.of("added.txt", "owned.txt"), retry.published());
        assertEquals(List.of("edited.txt"), retry.skippedUserFiles());
        assertEquals("updated", Files.readString(activeRoot.resolve("owned.txt")));
        assertThrows(IllegalStateException.class, () -> batch.generator().text("late.txt", "late"));

        DataGenerationBatch next = DataGenerationBatch.open(activeRoot, "after_mods");
        next.generator().text("added.txt", "again");
        next.generator().text("owned.txt", "again");
        assertEquals(retry.published(), next.publish().published());
    }

    @Test
    void concurrentEditAfterPlanningStopsPublicationWithoutClobberingTheUserFile() throws Exception {
        DataGenerationBatch seed = DataGenerationBatch.open(activeRoot, "after_mods");
        seed.generator().text("second.txt", "old");
        seed.publish();
        Path manifest = stateDir.resolve("after_mods/manifest.json");
        String original = Files.readString(manifest);

        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        batch.generator().text("first.txt", "new");
        batch.generator().text("second.txt", "updated");
        batch.setMoveFailureForTest(target -> {
            if (target.equals(activeRoot.resolve("first.txt"))) {
                try {
                    Files.writeString(activeRoot.resolve("second.txt"), "manual");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return false;
        });

        IllegalStateException failure = assertThrows(IllegalStateException.class, batch::publish);
        assertTrue(failure.getMessage().contains("Active file changed"), failure.getMessage());
        assertFalse(Files.exists(activeRoot.resolve("first.txt")));
        assertEquals("manual", Files.readString(activeRoot.resolve("second.txt")));
        assertEquals("new", Files.readString(batch.stateCandidate().resolve("first.txt")));
        assertEquals(original, Files.readString(manifest));
    }

    @Test
    void incompleteRollbackKeepsBackupsAcrossTheNextOpen() throws Exception {
        Path owned = activeRoot.resolve("owned.txt");
        Path manifest = stateDir.resolve("after_mods/manifest.json");
        DataGenerationBatch seed = DataGenerationBatch.open(activeRoot, "after_mods");
        seed.generator().text("owned.txt", "old");
        seed.publish();

        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        batch.generator().text("owned.txt", "updated");
        AtomicBoolean manifestAttempted = new AtomicBoolean();
        batch.setMoveFailureForTest(target -> {
            if (target.equals(manifest)) manifestAttempted.set(true);
            return target.equals(manifest) || (target.equals(owned) && manifestAttempted.get());
        });

        IllegalStateException failure = assertThrows(IllegalStateException.class, batch::publish);
        assertTrue(failure.getMessage().contains("incomplete"), failure.getMessage());
        assertTrue(failure.getCause().getSuppressed().length > 0);
        DataGenerationBatch.open(activeRoot, "after_mods");
        try (var files = Files.walk(stateDir)) {
            Path backup = files.filter(path -> path.endsWith("owned.txt")).findFirst().orElseThrow();
            assertEquals("old", Files.readString(backup));
        }
    }

    @Test
    void userOwnedFilesAreNeverOverwritten() throws Exception {
        DataGenerationBatch first = DataGenerationBatch.open(activeRoot, "after_mods");
        first.generator().json("u/tracked.json", "{\"generator\":\"v1\"}");
        first.publish();
        // The user hand-edits a generator-owned file after the batch.
        Files.writeString(activeRoot.resolve("u/tracked.json"), "{\"user\":\"edited\"}",
                StandardCharsets.UTF_8);
        // The user also owns a file no batch ever produced.
        Files.createDirectories(activeRoot.resolve("u"));
        Files.writeString(activeRoot.resolve("u/foreign.json"), "{\"user\":\"own\"}",
                StandardCharsets.UTF_8);

        DataGenerationBatch second = DataGenerationBatch.open(activeRoot, "after_mods");
        second.generator().json("u/tracked.json", "{\"generator\":\"v2\"}");
        second.generator().json("u/foreign.json", "{\"generator\":\"intrudes\"}");
        second.generator().json("u/fresh.json", "{\"generator\":\"new\"}");
        DataGenerationBatch.PublishResult result = second.publish();

        assertEquals("{\"user\":\"edited\"}", Files.readString(activeRoot.resolve("u/tracked.json")),
                "a user-edited file must never be overwritten by generated output");
        assertEquals("{\"user\":\"own\"}", Files.readString(activeRoot.resolve("u/foreign.json")),
                "a user-owned file unknown to every previous manifest must never be overwritten");
        assertEquals("{\"generator\":\"new\"}", Files.readString(activeRoot.resolve("u/fresh.json")));
        assertEquals(2, result.skippedUserFiles().size());
        assertTrue(result.skippedUserFiles().contains("u/tracked.json"));
        assertTrue(result.skippedUserFiles().contains("u/foreign.json"));
    }

    @Test
    void outputsOfEarlierBatchesAbsentFromCurrentBatchAreRetained() throws Exception {
        DataGenerationBatch first = DataGenerationBatch.open(activeRoot, "after_mods");
        first.generator().json("gen/a.json", "{}");
        first.generator().json("gen/b.json", "{}");
        first.publish();

        DataGenerationBatch second = DataGenerationBatch.open(activeRoot, "after_mods");
        second.generator().json("gen/c.json", "{}");
        second.publish();

        assertTrue(Files.isRegularFile(activeRoot.resolve("gen/a.json")),
                "script-generated data is not unconditionally regenerable; earlier outputs are kept");
        assertTrue(Files.isRegularFile(activeRoot.resolve("gen/b.json")));
        assertTrue(Files.isRegularFile(activeRoot.resolve("gen/c.json")));
        // A later batch may still regenerate files that remain manifest-owned.
        DataGenerationBatch third = DataGenerationBatch.open(activeRoot, "after_mods");
        third.generator().json("gen/a.json", "{\"regenerated\":true}");
        third.publish();
        assertEquals("{\"regenerated\":true}", Files.readString(activeRoot.resolve("gen/a.json")));
    }

    @Test
    void sealedGeneratorRejectsFurtherWritesButKeepsReadBack() throws Exception {
        DataGenerationBatch batch = DataGenerationBatch.open(activeRoot, "after_mods");
        batch.generator().json("gen/one.json", "{\"one\":1}");
        batch.publish();

        assertNotNull(batch.generator().getJson("gen/one.json"));
        IllegalStateException sealed = assertThrows(IllegalStateException.class,
                () -> batch.generator().json("gen/two.json", "{}"));
        assertTrue(sealed.getMessage().contains("already published"), sealed.getMessage());
        assertFalse(Files.exists(activeRoot.resolve("gen/two.json")));
        assertThrows(IllegalStateException.class, batch::publish,
                "publishing the same batch twice must be rejected");
    }

    @Test
    void openWipesStaleScratchOfTheSameStage() throws Exception {
        DataGenerationBatch stale = DataGenerationBatch.open(activeRoot, "after_mods");
        stale.generator().json("gen/stale.json", "{}");
        Files.writeString(stale.stateCandidate().resolve("leftover.txt"), "leftover",
                StandardCharsets.UTF_8);

        DataGenerationBatch fresh = DataGenerationBatch.open(activeRoot, "after_mods");

        assertFalse(Files.exists(fresh.stateCandidate().resolve("gen/stale.json")),
                "a new batch for the same stage must start from a clean candidate area");
        assertFalse(Files.exists(fresh.stateCandidate().resolve("leftover.txt")));
    }
}
