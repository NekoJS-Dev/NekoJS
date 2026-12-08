package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Scope;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Stage;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.preflight.ScriptPreflightRunner;
import com.tkisor.nekojs.core.compiler.NekoCompilationPipeline;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.compiler.NekoSourceMapBuilder;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ScriptPathProvider;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import graal.graalvm.polyglot.Source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import com.tkisor.nekojs.core.error.NekoSourceMapView;

/**
 * Prepared module cache (prepared layer for Script Preparation and Module Resolution/Cache).
 * Manages the cache of prepared modules and publishes source maps; preparation is delegated to
 * the {@link NekoModulePipeline} instance injected via the constructor.
 *
 * <p>Instances are held by the runtime owner ({@code NekoRuntimeRoot}) and injected into the
 * ScriptManager, module host, ESM linker, and reload coordinator. Production code no longer uses
 * static caches.
 *
 * <p>Invalidation: the {@link FileStamp} covers file metadata and content, captured frontend
 * identity and revision, and ordered checks.
 * Overwrites with the same stamp and length but different content are detected; path or mode
 * changes produce different keys.
 */
public final class NekoModulePipelineCache implements AutoCloseable {
    private final NekoModulePipeline pipeline;
    private final Map<Path, PreparedEntry> preparedCache = new ConcurrentHashMap<>();
    private final Map<String, Source> builtinSources;
    private final BuiltinModuleTransformCache builtinTransforms;
    private final PipelinePreflight preflight;
    private ScriptType sessionType;
    private final SourceMapRegistry sourceMaps;
    private final NekoEsmVirtualModuleRegistry virtualModules;
    private final NekoTrustContext trustContext;
    private volatile boolean onlyLocalSources = true;

    /** Elevated native hooks cannot be authorized by a generation that prepared remote dependencies. */
    public boolean onlyLocalSources() { return onlyLocalSources; }
    private final BindingSchemaStore bindingSchema;
    private final CopyOnWriteArrayList<BiConsumer<Path, String>> preparationObservers = new CopyOnWriteArrayList<>();
    private final NekoModulePipelineCache owner;
    private final CopyOnWriteArrayList<NekoModulePipelineCache> sessions = new CopyOnWriteArrayList<>();
    private volatile ScriptBindingSchema.View bindingSchemaView;
    private volatile boolean closed;
    private Path packRoot;

    /** Opt-in units import physical libraries within their own content root only. */
    public void restrictToPackRoot(Path root) {
        if (owner == null || !preparedCache.isEmpty()) throw new IllegalStateException("[NEKO-1017] Package module policy must be set on a fresh session");
        packRoot = NekoCanonicalPath.pathOf(root);
    }

    public NekoModulePipelineCache(NekoModulePipeline pipeline, SourceMapRegistry sourceMaps,
                                   NekoEsmVirtualModuleRegistry virtualModules,
                                   NekoTrustContext trustContext) {
        this(pipeline, sourceMaps, virtualModules, trustContext, ScriptBindingSchema.emptyView(), null,
                new BindingSchemaStore());
    }

    public NekoModulePipelineCache(NekoModulePipeline pipeline, SourceMapRegistry sourceMaps,
                                   NekoEsmVirtualModuleRegistry virtualModules,
                                   NekoTrustContext trustContext,
                                   ScriptBindingSchema.View bindingSchemaView) {
        this(pipeline, sourceMaps, virtualModules, trustContext, bindingSchemaView, null,
                new BindingSchemaStore());
    }

    private NekoModulePipelineCache(NekoModulePipeline pipeline, SourceMapRegistry sourceMaps,
                                    NekoEsmVirtualModuleRegistry virtualModules,
                                    NekoTrustContext trustContext, ScriptBindingSchema.View bindingSchemaView,
                                    NekoModulePipelineCache owner, BindingSchemaStore bindingSchema) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
        this.sourceMaps = Objects.requireNonNull(sourceMaps, "sourceMaps");
        this.virtualModules = Objects.requireNonNull(virtualModules, "virtualModules");
        this.trustContext = Objects.requireNonNull(trustContext, "trustContext");
        this.bindingSchema = Objects.requireNonNull(bindingSchema, "bindingSchema");
        this.bindingSchemaView = Objects.requireNonNull(bindingSchemaView, "bindingSchemaView");
        this.owner = owner;
        this.builtinSources = owner == null ? new ConcurrentHashMap<>() : owner.builtinSources;
        this.builtinTransforms = owner == null ? new BuiltinModuleTransformCache() : owner.builtinTransforms;
        this.preflight = owner == null ? new PipelinePreflight(pipeline.selection(), sourceMaps) : owner.preflight;
    }

    /**
     * Open a generation-owned module session under this runtime owner.
     *
     * <p>The pipeline, trust context and path roots are shared immutable policy, while prepared
     * entries, source maps, virtual sources and preparation observations are private to the
     * returned session. Only the root owner can open a session; a child cannot become another
     * session factory or long-lived runtime owner.
     * Pure built-in transformations are bounded root-owned products shared across sessions;
     * each session still reads and authorizes files and validates its own binding schema.
     */
    public NekoModulePipelineCache openSession() {
        return openSession(ScriptBindingSchema.emptyView());
    }

    /** Open a session with the schema snapshot chosen by its generation owner. */
    public NekoModulePipelineCache openSession(ScriptBindingSchema.View bindingSchemaView) {
        return openSession(null, bindingSchemaView);
    }

    public NekoModulePipelineCache openSession(ScriptType type, ScriptBindingSchema.View bindingSchemaView) {
        if (owner != null) {
            throw new IllegalStateException("Only the root NekoModulePipelineCache can open sessions");
        }
        NekoModulePipelineCache root = this;
        if (root.closed) {
            throw new IllegalStateException("NekoModulePipelineCache owner is closed");
        }
        NekoModulePipelineCache session = new NekoModulePipelineCache(
                root.pipeline,
                new SourceMapRegistry(root.sourceMaps.root()),
                new NekoEsmVirtualModuleRegistry(root.virtualModules.root().getParent()),
                root.trustContext,
                Objects.requireNonNull(bindingSchemaView, "bindingSchemaView"),
                root,
                root.bindingSchema);
        session.sessionType = type;
        root.sessions.add(session);
        return session;
    }

    /** Close a generation session and discard only its mutable module state. */
    public void closeSession() {
        if (owner == null) {
            clear();
            return;
        }
        clearLocal();
        closed = true;
        owner.sessions.remove(this);
    }

    /** Close the runtime owner and all generation sessions; unlike clear(), this is terminal. */
    private void closeOwner() {
        if (owner != null) {
            throw new IllegalStateException("Only the root NekoModulePipelineCache can close its owner");
        }
        if (closed) {
            return;
        }
        closed = true;
        builtinTransforms.close();
        for (NekoModulePipelineCache session : sessions.toArray(NekoModulePipelineCache[]::new)) {
            session.closeSession();
        }
        clearLocal();
        bindingSchema.close();
        try {
            preflight.close();
        } catch (ScriptPreflightRunner.ProviderFailure failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    @Override
    public void close() {
        if (owner == null) {
            closeOwner();
        } else {
            closeSession();
        }
    }

    /** Whether both caches belong to the same root runtime owner. */
    public boolean belongsToSameOwner(NekoModulePipelineCache other) {
        return other != null && rootOwner() == other.rootOwner();
    }

    /** Runtime composition roots may only be built from the owner cache, never a generation child. */
    public boolean isRootOwner() {
        return owner == null;
    }

    /**
     * Prepare immutable bundled Node code once per runtime owner, never guest module state.
     * Every Context must still evaluate the Source; plugin and user modules use their own paths.
     * Clear/close follows the existing serialized runtime lifecycle, not concurrent revocation.
     */
    public Source prepareBuiltinSource(String resourcePath, Supplier<Source> preparation) {
        ensureOpen();
        rootOwner().ensureOpen();
        Objects.requireNonNull(resourcePath, "resourcePath");
        if (!resourcePath.startsWith("nekojs/node/")) {
            throw new IllegalArgumentException("Only bundled Node module resources may use builtin preparation");
        }
        Objects.requireNonNull(preparation, "preparation");
        return builtinSources.computeIfAbsent(resourcePath,
                ignored -> Objects.requireNonNull(preparation.get(), "prepared builtin source"));
    }

    public NekoPreparedModule prepare(Path path) throws IOException {
        return prepare(path, false, false);
    }

    NekoPreparedModule prepareEntry(Path path) throws IOException {
        return prepare(path, true, true);
    }

    private NekoPreparedModule prepare(Path path, boolean entry, boolean replacePathDiagnostics) throws IOException {
        ensureOpen();
        rootOwner().ensureOpen();
        Path key = key(path);
        NekoTrustApprovedSource approval = approvedSource(key);
        SourceSnapshot source = readSource(key);
        var schema = bindingSchemaView;
        var type = PipelinePreflight.scriptType(key, sessionType);
        try {
            pipeline.ensureBindingCurrent(key, source.binding());
            // Cache only successful preparation. On a hit, entry checks still use the live view.
            PreparedEntry cached = preparedCache.compute(key, (k, existing) -> {
                var findings = new ArrayList<ScriptPreflightRunner.Report>();
                try {
                    NekoPreparedModule prepared;
                    if (existing != null && existing.stamp().equals(source.stamp())) {
                        prepared = existing.prepared();
                        if (!entry) return existing;
                        if (replacePathDiagnostics && !existing.entry()) {
                            // An entry replaces prior path diagnostics. Rebuild dependency-only findings
                            // from the artifact and current schema rather than retain past findings.
                            findings.addAll(preflight.check(k, type, source.binding(), Stage.SOURCE, Scope.FULL,
                                    source.source(), null, schema));
                            findings.addAll(preflight.check(k, type, source.binding(), Stage.OUTPUT, Scope.FULL,
                                    prepared.code(), prepared.diagnosticSourceMap(), schema));
                        }
                    } else {
                        var result = pipeline.prepareCaptured(k, source.source(), approval, source.binding(),
                                schema, builtinTransforms, preflight, type);
                        prepared = result.module();
                        findings.addAll(result.findings());
                    }
                    if (entry) {
                        findings.addAll(preflight.check(k, type, source.binding(), Stage.SOURCE, Scope.BINDINGS_ONLY,
                                source.source(), null, schema));
                        findings.addAll(preflight.check(k, type, source.binding(), Stage.OUTPUT, Scope.BINDINGS_ONLY,
                                prepared.code(), prepared.diagnosticSourceMap(), schema));
                    }
                    pipeline.ensureBindingCurrent(k, source.binding());
                    preflight.publish(k, type, schema, findings);
                    return new PreparedEntry(source.stamp(), prepared, scriptTypeOf(k), entry);
                } catch (Exception failure) {
                    throw new PipelineException(failure);
                }
            });
            pipeline.ensureBindingCurrent(key, source.binding());
            publishSourceMap(key, cached.prepared());
            for (BiConsumer<Path, String> observer : preparationObservers) {
                observer.accept(key, cached.prepared().cacheKey());
            }
            return cached.prepared();
        } catch (PipelineException wrapper) {
            Throwable cause = wrapper.getCause();
            if (cause instanceof NekoModuleError staged) {
                // Propagate pipeline phase errors without modification: PREPARE errors are not re-marked as CACHE errors, preserving language location context.
                if (cause instanceof IOException io) {
                    throw io;
                }
                throw new IOException(staged.detail(), staged);
            }
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new IOException("Failed to prepare NekoJS module: " + key + ": " + NekoModuleError.rootMessage(cause), cause);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Failed to prepare NekoJS module: " + key + ": " + NekoModuleError.rootMessage(e), e);
        }
    }

    /** Checks entries for the fallback guest loader, which cannot accept a prepared module. */
    public void validateEntryBindings(Path path) throws IOException {
        ensureOpen();
        rootOwner().ensureOpen();
        if (pipeline.memberValidationEnabled()) prepare(path, true, false);
    }

    public ScriptFilePolicy filePolicy() {
        return pipeline.filePolicy();
    }

    public LanguagePipelineSelection languagePipelines() {
        return pipeline.selection();
    }

    /**
     * Prepares a JSON source through the same trust boundary as executable modules.
     * JSON lacks a language compiler, but it is a resolved module source and must be
     * protected against execution-side bypasses.
     */
    public String prepareJson(Path path) throws IOException {
        ensureOpen();
        Path key = key(path);
        approvedSource(key);
        try {
            String source = Files.readString(key);
            String executionKey = jsonExecutionKey(key, source);
            for (BiConsumer<Path, String> observer : preparationObservers) {
                observer.accept(key, executionKey);
            }
            return source;
        } catch (IOException failure) {
            throw NekoModuleError.cache(NekoModuleError.displayPath(key),
                    "Cannot read JSON module source: " + failure.getMessage(), failure);
        }
    }

    /** Internal carrier to tunnel checked exceptions out of the ConcurrentHashMap compute lambda. */
    private static final class PipelineException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        PipelineException(Throwable cause) { super(cause); }
    }

    /** Clear all prepared entries and corresponding source maps in this instance (runtime owner release semantics). */
    public void clear() {
        builtinTransforms.clear();
        if (owner == null) {
            for (NekoModulePipelineCache session : sessions.toArray(NekoModulePipelineCache[]::new)) {
                session.closeSession();
            }
        }
        clearLocal();
    }

    private void clearLocal() {
        preparedCache.clear();
        if (owner == null) {
            builtinSources.clear();
        }
        sourceMaps.clear();
        virtualModules.clear();
        preparationObservers.clear();
    }

    /**
     * Clear only the prepared module cache and corresponding source maps for the specified {@link ScriptType} in this instance.
     * Each script root directory is a disjoint subtree under {@code nekojs/<name>_scripts}, so the type is deduced from the key;
     * keys not under any type script directory (e.g., node_modules, shared across types) are unaffected. The parameterless {@link #clear()}
     * maintains full-clear semantics, used by ModuleReloadCoordinator, etc., for explicit full-clear paths.
     */
    public void clear(ScriptType type) {
        if (type == null) {
            clear();
            return;
        }
        if (owner == null) {
            for (NekoModulePipelineCache session : sessions) {
                session.clear(type);
            }
        }
        preparedCache.entrySet().removeIf(entry -> entry.getValue().type() == type);
        builtinTransforms.invalidate(path -> scriptTypeOf(path) == type);
        sourceMaps.clearByScriptType(type);
        virtualModules.clear(type);
    }

    public void invalidate(Path path) {
        ensureOpen();
        if (path == null) {
            return;
        }
        Path key = key(path);
        preparedCache.remove(key);
        builtinTransforms.invalidate(key::equals);
        relativePath(key).ifPresent(sourceMaps::clear);
    }

    /** Controlled read-only diagnostic: number of prepared entries owned by this runtime. */
    public int preparedEntryCount() {
        int count = preparedCache.size();
        if (owner == null) {
            for (NekoModulePipelineCache session : sessions) {
                count += session.preparedEntryCount();
            }
        }
        return count;
    }

    /** Bind the immutable schema view belonging to this active/candidate generation. */
    public void installBindingSchemaView(ScriptBindingSchema.View view) {
        this.bindingSchemaView = Objects.requireNonNull(view, "bindingSchemaView");
    }

    public ScriptBindingSchema.View bindingSchemaView() {
        return bindingSchemaView;
    }

    /**
     * Installs the active schema on this runtime owner. Mutable store is package-private;
     * only {@link NekoModulePipelineCache} can install active views or drive candidate transactions.
     */
    void installActiveBindingSchema(ScriptType type,
            Map<String, ScriptBindingSchema.BindingMembers> schemas, Set<String> globals) {
        rootOwner().bindingSchema.installActive(type, schemas, globals);
    }

    /**
     * Active schema view for a new generation. Internal seam consumed by
     * {@code ScriptManager} and {@code ScriptEnvironmentFactory}.
     */
    public ScriptBindingSchema.View activeBindingSchemaView(ScriptType type) {
        return rootOwner().bindingSchema.activeView(type);
    }

    /** Captures the active schema/global snapshot for a reload transaction. */
    public ScriptBindingSchema.Snapshot snapshotBindingSchema(ScriptType type) {
        return rootOwner().bindingSchema.snapshot(type);
    }

    /** Opens a candidate schema transaction for the next generation. For the owner only. */
    public ScriptBindingSchema.View beginBindingSchemaCandidate(Object token, ScriptType type,
            Map<String, ScriptBindingSchema.BindingMembers> schemas, Set<String> globals, Object diagnosticContext) {
        return rootOwner().bindingSchema.beginCandidate(token, type, schemas, globals,
                ScriptBindingSchema.diagnosticReporter(diagnosticContext));
    }

    /** Publishes exactly one candidate view at the generation commit point. For the owner only. */
    public ScriptBindingSchema.View commitBindingSchemaCandidate(Object token) {
        return rootOwner().bindingSchema.commitCandidate(token);
    }

    /** Discards a candidate schema after a generation fails. For the owner only. */
    public void discardBindingSchemaCandidate(Object token) {
        rootOwner().bindingSchema.discardCandidate(token);
    }

    /** Restores an active schema/global snapshot after a failed reload. For the owner only. */
    public void restoreBindingSchema(ScriptType type, ScriptBindingSchema.Snapshot snapshot) {
        rootOwner().bindingSchema.restore(type, snapshot);
    }

    SourceMapRegistry sourceMaps() {
        return sourceMaps;
    }

    NekoEsmVirtualModuleRegistry virtualModules() {
        return virtualModules;
    }

    /** Registers the host's observer for direct linker/rewriter preparation calls and returns it. */
    BiConsumer<Path, String> registerPreparationObserver(BiConsumer<Path, String> observer) {
        if (observer != null) {
            preparationObservers.add(observer);
        }
        return observer;
    }

    /** Removes an observer registered earlier; the host/context close path calls this. */
    void unregisterPreparationObserver(BiConsumer<Path, String> observer) {
        if (observer != null) {
            preparationObservers.remove(observer);
        }
    }

    int preparationObserverCount() {
        return preparationObservers.size();
    }

    /** Single owner for JSON execution identity used by preparation and host cache checks. */
    String jsonExecutionKey(Path path, String source) {
        Path key = key(path);
        String moduleId = relativePath(key).orElse(key.toString().replace('\\', '/'));
        return NekoModuleHash.jsonExecutionKey(moduleId, source);
    }

    /** A native ESM replacement and its ranges in the prepared and rewritten source. */
    record RewriteSpan(int originalStart, int originalEnd, int generatedStart, int generatedEnd) {}

    /**
     * Compose the map for a virtual rewritten module. Compiler authored sources/content and
     * original mappings are retained; only generated coordinates are shifted over replacements.
     * Segments inside replacement text are deliberately conservative and point at the authored
     * mapping immediately before the replacement.
     */
    String composeRewrittenSourceMap(NekoPreparedModule prepared, String generatedSource,
                                     List<RewriteSpan> rewriteSpans) {
        if (prepared == null || prepared.sourceMap() == null || prepared.sourceMap().isBlank()) {
            return null;
        }
        if (Objects.equals(prepared.code(), generatedSource)) {
            return prepared.sourceMap();
        }
        try {
            JsonObject root = JsonParser.parseString(prepared.sourceMap()).getAsJsonObject();
            List<MapSegment> original = decodeMap(root.get("mappings").getAsString());
            if (original.isEmpty()) {
                return conservativeRewrittenMap(prepared, generatedSource);
            }
            String originalCode = prepared.code();
            int[] originalLineStarts = lineStartOffsets(originalCode);
            int[] generatedLineStarts = lineStartOffsets(generatedSource);
            int originalLength = originalCode.length();
            int generatedLength = generatedSource.length();
            List<RewriteSpan> spans = rewriteSpans == null ? List.of() : rewriteSpans.stream()
                    .sorted(Comparator.comparingInt(RewriteSpan::originalStart)).toList();
            List<MapSegment> composed = new ArrayList<>(original.size());
            for (MapSegment segment : original) {
                int originalOffset = offsetOf(originalLineStarts, originalLength,
                        segment.generatedLine(), segment.generatedColumn());
                int generatedOffset = rewrittenOffset(originalOffset, spans);
                Position generated = positionOf(generatedLineStarts, generatedLength, generatedOffset);
                composed.add(segment.withGenerated(generated.line(), generated.column()));
            }
            for (RewriteSpan span : spans) {
                MapSegment anchor = anchorAtOrBefore(original,
                        positionOf(originalLineStarts, originalLength, span.originalStart()));
                if (anchor == null) continue;
                Position start = positionOf(generatedLineStarts, generatedLength, span.generatedStart());
                int generatedLine = start.line();
                int generatedColumn = start.column();
                String replacement = generatedSource.substring(
                        Math.max(0, Math.min(span.generatedStart(), generatedLength)),
                        Math.max(0, Math.min(span.generatedEnd(), generatedLength)));
                for (String line : replacement.split("\\n", -1)) {
                    composed.add(new MapSegment(generatedLine, generatedColumn,
                            anchor.sourceIndex(), anchor.originalLine(), anchor.originalColumn(), anchor.nameIndex()));
                    generatedLine++;
                    generatedColumn = 0;
                }
            }
            root.addProperty("mappings", encodeMap(composed));
            return root.toString();
        } catch (RuntimeException ignored) {
            // The prepared map was already accepted; fall back to a legal authored map.
            return conservativeRewrittenMap(prepared, generatedSource);
        }
    }

    private String conservativeRewrittenMap(NekoPreparedModule prepared, String generatedSource) {
        String authoredSource = prepared.code();
        try {
            JsonArray contents = JsonParser.parseString(prepared.sourceMap())
                    .getAsJsonObject().getAsJsonArray("sourcesContent");
            if (contents != null && !contents.isEmpty() && !contents.get(0).isJsonNull()) {
                authoredSource = contents.get(0).getAsString();
            }
        } catch (RuntimeException ignored) {
            // Keep the prepared generated source as the conservative authored fallback.
        }
        return NekoSourceMapBuilder.identity(Path.of(
                prepared.sourcePath() == null ? "unknown.js" : prepared.sourcePath()), authoredSource, generatedSource);
    }

    private static List<MapSegment> decodeMap(String mappings) {
        List<MapSegment> result = new ArrayList<>();
        int sourceIndex = 0;
        int originalLine = 0;
        int originalColumn = 0;
        int nameIndex = 0;
        String[] lines = mappings == null ? new String[0] : mappings.split(";", -1);
        for (int line = 0; line < lines.length; line++) {
            int generatedColumn = 0;
            if (lines[line].isEmpty()) continue;
            for (String encoded : lines[line].split(",")) {
                List<Integer> values = decodeVlq(encoded);
                if (values.isEmpty()) continue;
                generatedColumn += values.get(0);
                if (values.size() < 4) continue;
                sourceIndex += values.get(1);
                originalLine += values.get(2);
                originalColumn += values.get(3);
                if (values.size() >= 5) nameIndex += values.get(4);
                result.add(new MapSegment(line, generatedColumn, sourceIndex, originalLine, originalColumn,
                        values.size() >= 5 ? nameIndex : -1));
            }
        }
        return result;
    }

    private static List<Integer> decodeVlq(String encoded) {
        List<Integer> result = new ArrayList<>();
        int value = 0;
        int shift = 0;
        for (int i = 0; i < encoded.length(); i++) {
            int digit = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
                    .indexOf(encoded.charAt(i));
            if (digit < 0) return List.of();
            value |= (digit & 31) << shift;
            if ((digit & 32) == 0) {
                int decoded = value >> 1;
                result.add((value & 1) == 0 ? decoded : -decoded);
                value = 0;
                shift = 0;
            } else {
                shift += 5;
            }
        }
        return result;
    }

    private static String encodeMap(List<MapSegment> segments) {
        segments.sort(Comparator.comparingInt(MapSegment::generatedLine)
                .thenComparingInt(MapSegment::generatedColumn)
                .thenComparingInt(MapSegment::sourceIndex)
                .thenComparingInt(MapSegment::originalLine)
                .thenComparingInt(MapSegment::originalColumn));
        StringBuilder out = new StringBuilder();
        int currentLine = 0;
        int previousSource = 0;
        int previousOriginalLine = 0;
        int previousOriginalColumn = 0;
        int previousName = 0;
        int previousGeneratedColumn = 0;
        boolean firstInLine = true;
        MapSegment previous = null;
        for (MapSegment segment : segments) {
            if (previous != null && previous.generatedLine() == segment.generatedLine()
                    && previous.generatedColumn() == segment.generatedColumn()
                    && previous.sourceIndex() == segment.sourceIndex()
                    && previous.originalLine() == segment.originalLine()
                    && previous.originalColumn() == segment.originalColumn()
                    && previous.nameIndex() == segment.nameIndex()) continue;
            while (currentLine < segment.generatedLine()) {
                out.append(';');
                currentLine++;
                previousGeneratedColumn = 0;
                firstInLine = true;
            }
            if (!firstInLine) out.append(',');
            encodeVlq(out, segment.generatedColumn() - previousGeneratedColumn);
            encodeVlq(out, segment.sourceIndex() - previousSource);
            encodeVlq(out, segment.originalLine() - previousOriginalLine);
            encodeVlq(out, segment.originalColumn() - previousOriginalColumn);
            if (segment.nameIndex() >= 0) {
                encodeVlq(out, segment.nameIndex() - previousName);
                previousName = segment.nameIndex();
            }
            previousGeneratedColumn = segment.generatedColumn();
            previousSource = segment.sourceIndex();
            previousOriginalLine = segment.originalLine();
            previousOriginalColumn = segment.originalColumn();
            firstInLine = false;
            previous = segment;
        }
        return out.toString();
    }

    private static void encodeVlq(StringBuilder out, int value) {
        int vlq = value < 0 ? ((-value) << 1) + 1 : value << 1;
        do {
            int digit = vlq & 31;
            vlq >>>= 5;
            if (vlq > 0) digit |= 32;
            out.append("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".charAt(digit));
        } while (vlq > 0);
    }

    private static MapSegment anchorAtOrBefore(List<MapSegment> segments, Position position) {
        MapSegment anchor = null;
        for (MapSegment segment : segments) {
            if (segment.generatedLine() < 0) continue;
            if (segment.generatedLine() < position.line()
                    || segment.generatedLine() == position.line() && segment.generatedColumn() <= position.column()) {
                anchor = segment;
            }
            else break;
        }
        return anchor == null && !segments.isEmpty() ? segments.get(0) : anchor;
    }

    private static int rewrittenOffset(int originalOffset, List<RewriteSpan> spans) {
        int delta = 0;
        for (RewriteSpan span : spans) {
            if (originalOffset < span.originalStart()) return originalOffset + delta;
            if (originalOffset < span.originalEnd()) return span.generatedStart();
            delta += (span.generatedEnd() - span.generatedStart()) - (span.originalEnd() - span.originalStart());
        }
        return originalOffset + delta;
    }

    private static int[] lineStartOffsets(String source) {
        int lineCount = 1;
        for (int i = source.indexOf('\n'); i >= 0; i = source.indexOf('\n', i + 1)) {
            lineCount++;
        }
        int[] starts = new int[lineCount];
        int line = 1;
        for (int i = source.indexOf('\n'); i >= 0; i = source.indexOf('\n', i + 1)) {
            starts[line++] = i + 1;
        }
        return starts;
    }

    private static int offsetOf(int[] lineStarts, int sourceLength, int line, int column) {
        int safeLine = Math.max(0, line);
        if (safeLine >= lineStarts.length) {
            return sourceLength;
        }
        int offset = lineStarts[safeLine];
        int safeColumn = Math.max(0, column);
        return Math.min(sourceLength, offset + safeColumn);
    }

    private static Position positionOf(int[] lineStarts, int sourceLength, int offset) {
        int safe = Math.max(0, Math.min(sourceLength, offset));
        int idx = Arrays.binarySearch(lineStarts, safe);
        int line = idx >= 0 ? idx : (-idx) - 2;
        return new Position(line, safe - lineStarts[line]);
    }

    private record MapSegment(int generatedLine, int generatedColumn, int sourceIndex,
                              int originalLine, int originalColumn, int nameIndex) {
        MapSegment withGenerated(int line, int column) {
            return new MapSegment(line, column, sourceIndex, originalLine, originalColumn, nameIndex);
        }
    }

    private record Position(int line, int column) {}

    /** Controlled read-only view for execution-side filesystem integration. */
    public NekoVirtualModuleView virtualModuleView() {
        return virtualModules;
    }

    /** Controlled read-only view for execution-side diagnostics. */
    public NekoSourceMapView sourceMapView() {
        return sourceMaps;
    }

    NekoTrustApprovedSource approvedSource(Path path) throws IOException {
        ensureOpen();
        if (packRoot != null && !NekoCanonicalPath.isWithin(NekoCanonicalPath.of(path), NekoCanonicalPath.of(packRoot))) {
            throw new IOException("[NEKO-1017] Package physical import escapes its content root; use a declared capability for cross-package calls: " + path);
        }
        NekoTrustApprovedSource approval = trustContext.approvalFor(path);
        if (approval == null || !approval.covers(path)) {
            NekoModuleIdentity identity;
            try {
                identity = pipeline.identify(path);
            } catch (RuntimeException unsupportedExtension) {
                // JSON is prepared as data rather than as a language module. Trust still
                // rejects it during authorization, before compiler discovery runs.
                if (!isJson(path)) {
                    throw NekoModuleError.denied(NekoModuleError.displayPath(path), "unknown",
                            NekoModuleMode.AUTO, approval, "module dependency has no valid trust context");
                }
                identity = new NekoModuleIdentity("json", NekoModuleMode.AUTO);
            }
            throw NekoModuleError.denied(NekoModuleError.displayPath(path), identity.languageId(), identity.requestedMode(),
                    approval, "module dependency has no valid trust context");
        }
        if (approval.kind() != NekoTrustApprovedSource.Kind.LOCAL_TRUSTED) onlyLocalSources = false;
        return approval;
    }

    private SourceSnapshot readSource(Path path) throws IOException {
        String source;
        try {
            source = Files.readString(path);
        } catch (IOException failure) {
            throw NekoModuleError.cache(NekoModuleError.displayPath(path), "Cannot read module source: " + failure.getMessage(), failure);
        }
        NekoModulePipeline.LanguageBinding binding;
        try {
            binding = pipeline.captureBinding(path);
        } catch (Exception failure) {
            throw NekoModuleError.prepare(NekoModuleError.displayPath(path), "unknown", NekoModuleMode.AUTO,
                    NekoModuleError.rootMessage(failure), failure);
        }
        FileStamp stamp;
        try {
            stamp = FileStamp.read(path, source, binding);
        } catch (IOException failure) {
            throw NekoModuleError.cache(NekoModuleError.displayPath(path), "Cannot stamp module source: " + failure.getMessage(), failure);
        }
        return new SourceSnapshot(stamp, source, binding);
    }

    private void publishSourceMap(Path path, NekoPreparedModule prepared) {
        if (prepared.sourceMap() == null || prepared.sourceMap().isBlank()) {
            return;
        }
        // The prepared module's cache key travels with its source map, so mapped
        // diagnostics can tell which prepared revision produced the executing code.
        relativePath(path).ifPresent(relativePath -> sourceMaps.register(relativePath,
                prepared.sourceMap(), prepared.prependedLineCount(), prepared.cacheKey()));
    }

    private static Path key(Path path) {
        return NekoCanonicalPath.pathOf(path);
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("NekoModulePipelineCache session is closed");
        }
    }

    private NekoModulePipelineCache rootOwner() {
        return owner == null ? this : owner;
    }

    private Optional<String> relativePath(Path path) {
        String authored = ScriptPathProvider.authoredPath(path);
        if (authored != null && ScriptPathProvider.typeOf(path) != null) {
            return Optional.of(authored);
        }
        try {
            return Optional.of(sourceMaps.root().relativize(path).toString().replace('\\', '/'));
        } catch (Exception ignored) { // relative path computation fails → cache miss
            return Optional.empty();
        }
    }

    private static boolean isJson(Path path) {
        Path fileName = path == null ? null : path.getFileName();
        return fileName != null && fileName.toString().toLowerCase(Locale.ROOT).endsWith(".json");
    }

    /**
     * Deduce the {@link ScriptType} from the cache key (absolute path of the module file).
     * Script root directories follow the {@code <name>_scripts} naming convention (consistent with the
     * root-relative prefix convention in {@link SourceMapRegistry#clearByScriptType}). The first
     * path segment of the key, relative to the NekoJS root, is the type directory name.
     * Keys not under any type directory (e.g., node_modules) are treated as cross-type shared cache, returning null.
     */
    private ScriptType scriptTypeOf(Path key) {
        try {
            return ScriptPathProvider.typeOf(key);
        } catch (Exception ignored) { // Path resolution failed: treat as shared cache
            return null;
        }
    }

    private record SourceSnapshot(FileStamp stamp, String source,
                                  NekoModulePipeline.LanguageBinding binding) {}

    private record PreparedEntry(FileStamp stamp, NekoPreparedModule prepared, ScriptType type, boolean entry) {}

    /** Content fingerprints detect same-size rewrites even on coarse-grained filesystems. */
    private record FileStamp(long modifiedMillis, long size, String contentHash, NekoModuleIdentity identity,
                             long registryRevision, String frontendId, String frontendRevision,
                             LanguagePipelineSelection.Checks checks) {
        private static FileStamp read(Path path, String source, NekoModulePipeline.LanguageBinding binding) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            var frontend = binding.frontend();
            return new FileStamp(attributes.lastModifiedTime().toMillis(), attributes.size(),
                    NekoModuleHash.sha256(source), binding.identity(), binding.registryRevision(),
                    frontend == null ? null : frontend.id(), frontend == null ? null : frontend.implementationRevision(),
                    binding.checks());
        }
    }
}
