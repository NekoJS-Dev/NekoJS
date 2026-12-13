package com.tkisor.nekojs.wrapper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

/// One data generation batch shared by plugins and server scripts. {@link #open} isolates
/// candidate files from the active pack. The last write to a path wins within the batch;
/// {@link PublishResult#overwriteTrace()} records overwrites.
///
/// {@link #publish} runs {@link #validate} before replacing files. It skips and reports
/// user files, including edited generator output, and retains older files absent from this
/// batch. Failed candidates can be inspected until {@link #discard()} or the next open
/// for this stage.
public class DataGenerationBatch {

    /** Sibling state directory (never inside the pack root, so the pack never serves it). */
    public static final String STATE_DIR_NAME = ".nekojs-datagen";

    private final Path activeRoot;
    private final String stage;
    private final Path stateDir;
    private final Path candidateDir;
    private final Path manifestFile;
    private final DataGeneratorJS generator;
    private boolean published;

    private String contributor;
    private final Map<String, String> writeOwners = new LinkedHashMap<>();
    private final List<String> overwriteTrace = new ArrayList<>();
    /** Test-only fault injection: when set, a publish move whose TARGET matches fails. */
    private Predicate<Path> moveFailure;

    private DataGenerationBatch(Path activeRoot, String stage) {
        this.activeRoot = activeRoot;
        this.stage = stage;
        Path parent = activeRoot.getParent();
        this.stateDir = (parent == null ? activeRoot : parent).resolve(STATE_DIR_NAME).resolve(stage);
        this.candidateDir = stateDir.resolve("candidate");
        this.manifestFile = stateDir.resolve("manifest.json");
        this.generator = new DataGeneratorJS(candidateDir, stage);
        this.generator.setWriteObserver(this::recordWrite);
    }

    /// Clears stale candidates. Incomplete rollback backups are kept for recovery.
    public static DataGenerationBatch open(Path activeRoot, String stage) throws IOException {
        DataGenerationBatch batch = new DataGenerationBatch(activeRoot, stage == null ? "" : stage);
        deleteTree(batch.candidateDir);
        Files.createDirectories(batch.candidateDir);
        return batch;
    }

    /** The generator shared by every contributor of this batch (plugins and scripts). */
    public DataGeneratorJS generator() {
        return generator;
    }

    /** Active root this batch publishes into (the pack-visible data root). */
    public Path activeRoot() {
        return activeRoot;
    }

    /** Stage label carried by the generator (dispatch key of the script event). */
    public String stage() {
        return stage;
    }

    /** Package-private candidate area location (tests and diagnostics only). */
    Path stateCandidate() {
        return candidateDir;
    }

    /**
     * Label the contributor that is currently writing through the generator. Used for
     * per-file owner attribution (plugin FQN or {@code "script"}); {@code null} clears it.
     */
    public void setContributor(String label) {
        this.contributor = label;
    }

    private void recordWrite(String relativePath) {
        String owner = contributor == null ? "" : contributor;
        String previous = writeOwners.put(relativePath, owner);
        if (previous != null && !previous.equals(owner)) {
            overwriteTrace.add(relativePath + " (" + previous + " -> " + owner + ")");
        } else if (previous != null) {
            overwriteTrace.add(relativePath + " (" + owner + " rewrite)");
        }
    }

    /**
     * Validate the candidate area: every regular file must stay inside the candidate root,
     * every {@code .json} file must parse, and every file must be readable back. Returns the
     * validated relative paths in sorted order.
     */
    public List<String> validate() throws IOException {
        List<Path> files = candidateFiles();
        List<String> violations = new ArrayList<>();
        for (Path file : files) {
            String relative = candidateDir.relativize(file).toString().replace('\\', '/');
            if (!NekoJSPaths.isInside(file, candidateDir)) {
                violations.add(relative + ": escapes the candidate root");
                continue;
            }
            String content;
            try {
                content = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                violations.add(relative + ": unreadable (" + e.getMessage() + ")");
                continue;
            }
            if (relative.toLowerCase(Locale.ROOT).endsWith(".json")) {
                violations.addAll(strictJsonViolations(relative, content));
            }
        }
        if (!violations.isEmpty()) {
            throw new IllegalStateException("generateData candidate validation failed for stage '"
                    + stage + "'; nothing was published and the previous active data is retained: "
                    + String.join("; ", violations));
        }
        return files.stream().map(f -> candidateDir.relativize(f).toString().replace('\\', '/')).toList();
    }

    /// Uses lenient JSON syntax but rejects duplicate keys that {@link JsonParser} would overwrite.
    private static List<String> strictJsonViolations(String relative, String content) {
        try {
            JsonReader reader = new JsonReader(new StringReader(content));
            reader.setStrictness(Strictness.LENIENT);
            readStrictValue(reader);
            return List.of();
        } catch (RuntimeException | IOException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return List.of(relative + ": invalid JSON (" + message + ")");
        }
    }

    /** Recursive strict traversal: object names must be unique; leaf values are skipped. */
    private static void readStrictValue(JsonReader reader) throws IOException {
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                Set<String> names = new HashSet<>();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!names.add(name)) {
                        throw new IllegalStateException("duplicate object key '" + name + "'");
                    }
                    readStrictValue(reader);
                }
                reader.endObject();
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                while (reader.hasNext()) {
                    readStrictValue(reader);
                }
                reader.endArray();
            }
            default -> reader.skipValue();
        }
    }

    private record PlannedFile(String relative, String candidateHash, String previousHash) {}

    private record PublishPlan(List<PlannedFile> files, List<String> skipped, String manifest) {}

    private record Move(Path source, Path target, String hash) {}

    /// Replacing the manifest commits the batch. Earlier failures undo completed moves in reverse
    /// order; if recovery itself fails, the error identifies the directory containing the backups.
    public PublishResult publish() throws IOException {
        if (published) {
            throw new IllegalStateException("generateData batch for stage '" + stage + "' is already published");
        }
        List<String> candidates = validate();
        Files.createDirectories(activeRoot);
        Path transaction = Files.createTempDirectory(stateDir, "publish-");
        Path oldManifest = transaction.resolve("previous.json");
        Path newManifest = transaction.resolve("next.json");
        List<Move> moves = new ArrayList<>();
        PublishPlan plan;
        try {
            if (!Files.notExists(manifestFile, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(manifestFile, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Invalid manifest file: " + manifestFile);
                }
                Files.copy(manifestFile, oldManifest);
            }
            plan = prepare(candidates, readManifest(oldManifest));
            Files.writeString(newManifest, plan.manifest(), StandardCharsets.UTF_8);
            for (PlannedFile file : plan.files()) {
                Path source = candidateDir.resolve(file.relative());
                Path target = activeRoot.resolve(file.relative());
                if (file.previousHash() != null) {
                    if (!file.previousHash().equals(sha256Of(target))) {
                        throw new IOException("Active file changed: " + target);
                    }
                    move(target, transaction.resolve("files").resolve(file.relative()), file.previousHash(), moves);
                }
                if (!file.candidateHash().equals(sha256Of(source))) {
                    throw new IOException("Candidate changed: " + source);
                }
                move(source, target, file.candidateHash(), moves);
            }
            commitManifest(oldManifest, newManifest);
        } catch (IOException | RuntimeException failure) {
            rollback(moves, failure);
            boolean restored = failure.getSuppressed().length == 0;
            if (restored) cleanup(transaction);
            throw new IllegalStateException("generateData publish failed for stage '" + stage + "'; "
                    + (restored ? "changes rolled back" : "rollback incomplete; recovery files: " + transaction)
                    + ": " + failure.getMessage(), failure);
        }

        published = true;
        generator.sealForReadBack(activeRoot);
        cleanup(transaction);
        cleanup(candidateDir);
        return new PublishResult(plan.files().stream().map(PlannedFile::relative).toList(), plan.skipped(),
                List.copyOf(overwriteTrace), Map.copyOf(writeOwners));
    }

    private PublishPlan prepare(List<String> candidates, Map<String, String> manifest) throws IOException {
        List<PlannedFile> files = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (String relative : candidates) {
            Path target = activeRoot.resolve(relative);
            String previousHash = null;
            if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                previousHash = manifest.get(relative);
                if (previousHash == null || !previousHash.equals(sha256Of(target))) {
                    skipped.add(relative);
                    continue;
                }
            }
            String hash = sha256Of(candidateDir.resolve(relative));
            if (hash == null) throw new IOException("Unreadable candidate: " + relative);
            files.add(new PlannedFile(relative, hash, previousHash));
            manifest.put(relative, hash);
        }
        return new PublishPlan(List.copyOf(files), List.copyOf(skipped), manifestText(manifest));
    }

    private void move(Path source, Path target, String hash, List<Move> moves) throws IOException {
        Files.createDirectories(target.getParent());
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unexpected file at " + target);
        }
        moveForPublish(source, target);
        moves.add(new Move(source, target, hash));
    }

    private void commitManifest(Path previous, Path next) throws IOException {
        boolean hadManifest = Files.exists(previous);
        if (hadManifest ? Files.mismatch(previous, manifestFile) != -1
                : !Files.notExists(manifestFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Manifest changed during publication: " + manifestFile);
        }
        try {
            moveForPublish(next, manifestFile);
        } catch (IOException failure) {
            try {
                if (!hadManifest) {
                    Files.deleteIfExists(manifestFile);
                } else if (!Files.exists(manifestFile) || Files.mismatch(previous, manifestFile) != -1) {
                    Files.move(previous, manifestFile, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException recovery) {
                failure.addSuppressed(recovery);
            }
            throw failure;
        }
    }

    private void rollback(List<Move> moves, Throwable cause) {
        for (Move move : moves.reversed()) {
            try {
                if (!Files.notExists(move.source(), LinkOption.NOFOLLOW_LINKS)
                        || !move.hash().equals(sha256Of(move.target()))) {
                    throw new IOException("Cannot undo changed file: " + move.target());
                }
                moveForPublish(move.target(), move.source());
            } catch (IOException | RuntimeException recovery) {
                cause.addSuppressed(recovery);
            }
        }
    }

    private void cleanup(Path directory) {
        try {
            deleteTree(directory);
        } catch (IOException | UncheckedIOException error) {
            NekoJS.LOGGER.warn("Could not clean up generation directory {}", directory, error);
        }
    }

    /** Drop the candidate area without publishing (failure path cleanup). */
    public void discard() {
        cleanup(candidateDir);
    }

    private List<Path> candidateFiles() throws IOException {
        if (!Files.isDirectory(candidateDir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(candidateDir)) {
            return stream.filter(Files::isRegularFile)
                    .map(Path::normalize)
                    .sorted()
                    .toList();
        }
    }

    /// Files without a previous content hash are treated as user-owned.
    private Map<String, String> readManifest(Path manifestFile) {
        Map<String, String> files = new LinkedHashMap<>();
        if (!Files.isRegularFile(manifestFile)) {
            return files;
        }
        try {
            JsonElement json = JsonParser.parseString(Files.readString(manifestFile, StandardCharsets.UTF_8));
            if (json.isJsonObject()) {
                JsonElement stageElement = json.getAsJsonObject().get("stage");
                JsonElement filesElement = json.getAsJsonObject().get("files");
                if ((stageElement == null
                        || (stageElement.isJsonPrimitive() && stage.equals(stageElement.getAsString())))
                        && filesElement != null && filesElement.isJsonArray()) {
                    for (JsonElement entry : filesElement.getAsJsonArray()) {
                        if (entry.isJsonObject()) {
                            JsonObject object = entry.getAsJsonObject();
                            JsonElement path = object.get("path");
                            JsonElement hash = object.get("sha256");
                            if (path != null && path.isJsonPrimitive() && hash != null
                                    && hash.isJsonPrimitive()) {
                                files.put(path.getAsString(), hash.getAsString());
                            }
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // Without a recorded hash, an existing file is treated as user-owned.
            NekoJS.LOGGER.warn(
                    "generateData manifest for stage '{}' is unreadable ({}); treating every active file as user-owned — nothing will be overwritten",
                    stage, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return files;
    }

    private String manifestText(Map<String, String> files) {
        JsonObject json = new JsonObject();
        json.addProperty("version", 2);
        json.addProperty("stage", stage);
        JsonArray array = new JsonArray();
        new TreeSet<>(files.keySet()).forEach(path -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("path", path);
            entry.addProperty("sha256", files.get(path));
            array.add(entry);
        });
        json.add("files", array);
        return json.toString();
    }

    /** Hex sha256 of a regular file; {@code null} when unreadable (treated as user-owned). */
    private static String sha256Of(Path file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            return null;
        }
    }

    /// Publishes and restores files, falling back only when atomic moves are unavailable.
    void moveForPublish(Path source, Path target) throws IOException {
        if (moveFailure != null && moveFailure.test(target)) {
            throw new IOException("Injected publish failure for " + target);
        }
        try {
            if (target.equals(manifestFile)) {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (AtomicMoveNotSupportedException e) {
            if (target.equals(manifestFile)) Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(source, target);
        }
    }

    /** Test-only fault injection into {@link #moveForPublish} (see field). */
    void setMoveFailureForTest(Predicate<Path> failWhenTargetMatches) {
        this.moveFailure = failWhenTargetMatches;
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /** Outcome of a successful publish, for logging and verification. */
    public record PublishResult(
            List<String> published,
            List<String> skippedUserFiles,
            List<String> overwriteTrace,
            Map<String, String> owners) {
    }
}
