package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.annotation.CalledByDynamicCode;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.error.NekoSourceMapView;
import com.tkisor.nekojs.core.module.esm.NekoEsmDiagnostic;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkCache;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinker;
import com.tkisor.nekojs.core.module.esm.NekoEsmModuleRecordCache;
import com.tkisor.nekojs.core.module.esm.NekoEsmSpan;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.fs.ScriptPathProvider;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import graal.graalvm.polyglot.Source;
import graal.graalvm.polyglot.SourceSection;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import java.util.Locale;

/// Loads CommonJS and ES modules using the caller's Graal context and host access policy.
/// [NekoModuleError] records the failing stage (`RESOLVE`, `PREPARE`, `CACHE`, `LINK` or
/// `EXECUTE`) and the underlying cause when available.
public final class NekoScriptModuleLoaderHost {
    private final Context context;
    private final NekoModuleResolver resolver;
    private final NekoModulePipelineCache preparationCache;
    private final NekoEsmVirtualModuleRegistry virtualModules;
    private final StackTraceMapper stackTraceMapper;
    private final NekoEsmLinker esmLinker;
    private final NekoEsmLinkCache esmLinkCache;
    private final NekoEsmModuleRecordCache esmRecordCache;
    private final NekoNativeEsmSourceRewriter esmRewriter;
    private final NekoModuleDependencyGraph dependencyGraph;
    private final Map<String, ModuleState> moduleCache;
    private final Map<String, Long> moduleRevisions;
    private final Map<String, String> modulePreparedKeys;
    private final Map<String, Path> modulePaths;
    private final Set<String> resolutionFiles = ConcurrentHashMap.newKeySet();
    private final BiConsumer<Path, String> preparationObserver;
    private final ModuleReloadCoordinator reloadCoordinator;
    private final EsmModuleLifecycle esmLifecycle;
    private Value executor;
    private Value specialResolver;
    private Value moduleFactory;
    private Value jsonParser;
    /** Synthetic header lines the CommonJS guest wrapper adds; {@code 0} until the loader measures it. */
    private int cjsBodyLineOffset;

    /// @param preparationCache module preparation cache owned by the runtime session
    public NekoScriptModuleLoaderHost(Context context, NekoModuleResolver resolver,
                                       NekoModulePipelineCache preparationCache) {
        this.context = context;
        this.resolver = resolver.forHost(preparationCache, this::readResolutionFile);
        this.preparationCache = preparationCache;
        this.virtualModules = preparationCache.virtualModules();
        this.stackTraceMapper = new StackTraceMapper(preparationCache.sourceMaps(), virtualModules);
        this.esmLinker = new NekoEsmLinker(this.resolver, preparationCache);
        this.esmLinkCache = new NekoEsmLinkCache(esmLinker);
        this.esmRecordCache = new NekoEsmModuleRecordCache();
        this.esmRewriter = new NekoNativeEsmSourceRewriter(this.resolver, preparationCache, virtualModules,
                preparationCache.sourceMaps());
        this.dependencyGraph = new NekoModuleDependencyGraph();
        this.moduleCache = new ConcurrentHashMap<>();
        this.moduleRevisions = new ConcurrentHashMap<>();
        this.modulePreparedKeys = new ConcurrentHashMap<>();
        this.modulePaths = new ConcurrentHashMap<>();
        this.preparationObserver = this::observePreparedCacheEntry;
        this.reloadCoordinator = new ModuleReloadCoordinator(moduleCache, esmRecordCache, esmLinkCache, moduleRevisions, dependencyGraph, preparationCache);
        this.esmLifecycle = new EsmModuleLifecycle(esmRecordCache, esmLinkCache, dependencyGraph, esmRewriter,
                virtualModules, context, reloadCoordinator::revision, this::prepare);
        // Register only after every constructor-owned collaborator is initialized. If one of
        // those constructors fails, no partial host has published an observer to the session.
        preparationCache.registerPreparationObserver(preparationObserver);
    }

    /** Release this host's cache observer without owning or clearing the shared cache. */
    public void close() {
        preparationCache.unregisterPreparationObserver(preparationObserver);
    }

    public void registerApiModule(String id, String... names) {
        esmRewriter.registerApiModule(id, names);
    }

    /// Installs the loader bridge for dynamic calls from `internal/script-loader.js`.
    @CalledByDynamicCode
    public void configure(Value executor, Value moduleFactory, Value specialResolver, Value jsonParser) {
        configure(executor, moduleFactory, specialResolver, jsonParser, 0);
    }

    /**
     * Install the loader bridge. {@code cjsBodyLineOffset} is the number of synthetic lines the guest
     * compiler prepends to a CommonJS module body; the loader measures it so the host can translate a
     * reported guest line back onto the prepared module before resolving the authored position.
     */
    @CalledByDynamicCode
    public void configure(Value executor, Value moduleFactory, Value specialResolver, Value jsonParser,
                          int cjsBodyLineOffset) {
        this.executor = executor;
        this.specialResolver = specialResolver;
        this.moduleFactory = moduleFactory;
        this.jsonParser = jsonParser;
        this.cjsBodyLineOffset = Math.max(0, cjsBodyLineOffset);
    }

    NekoNativeEsmSourceRewriter esmRewriter() {
        return esmRewriter;
    }

    /// Receives an ES module namespace from dynamically evaluated JavaScript.
    @CalledByDynamicCode
    public void captureEsmNamespace(String moduleId, Value namespace) {
        captureEsmNamespace(moduleId, revision(moduleId), namespace);
    }

    @CalledByDynamicCode
    public void captureEsmNamespace(String moduleId, long revision, Value namespace) {
        esmRecordCache.captureNamespace(moduleId, revision, namespace);
    }

    @CalledByDynamicCode
    public void completeEsmNamespace(String moduleId, Value namespace) {
        completeEsmNamespace(moduleId, revision(moduleId), namespace);
    }

    @CalledByDynamicCode
    public void completeEsmNamespace(String moduleId, long revision, Value namespace) {
        esmRecordCache.completeNamespace(moduleId, revision, namespace);
    }

    @CalledByDynamicCode
    public void failEsmNamespace(String moduleId, Value failure) {
        failEsmNamespace(moduleId, revision(moduleId), failure);
    }

    @CalledByDynamicCode
    public void failEsmNamespace(String moduleId, long revision, Value failure) {
        esmRecordCache.failNamespace(moduleId, revision, toThrowable(failure));
    }

    // ---- Entry point loading: JS bridge invocation, also indirectly called by ScriptManager via Java ----

    @CalledByDynamicCode
    public Object loadEntry(String entryPath) throws IOException {
        NekoResolvedModule resolved = resolveEntryPath(entryPath);
        dependencyGraph.markEntry(resolved.id());
        refreshPreparedExecutionTree(resolved.id());
        if (resolved.special() || resolved.json()) return loadResolved(resolved);
        return loadPreparedSync(resolved, prepareEntry(resolved), true);
    }

    public CompletableFuture<?> loadEntryAsync(String entryPath) throws IOException {
        NekoResolvedModule resolved = resolveEntryPath(entryPath);
        dependencyGraph.markEntry(resolved.id());
        refreshPreparedExecutionTree(resolved.id());
        if (resolved.special() || resolved.json()) return loadResolvedAsync(resolved);
        return loadPreparedAsync(resolved, prepareEntry(resolved));
    }

    public NekoSourceMapView sourceMaps() {
        return preparationCache.sourceMapView();
    }

    public NekoVirtualModuleView virtualModules() {
        return preparationCache.virtualModuleView();
    }

    public Object requireFrom(String parentPath, String specifier) throws IOException {
        NekoResolvedModule resolved = resolveChildForRequire(parentPath, specifier);
        recordDependency(parentPath, resolved);
        return loadResolved(resolved);
    }

    public String resolveToString(String parentPath, String specifier) throws IOException {
        // require.resolve semantics: Direct error on bare module miss (see NekoModuleResolver.resolveForRequire)
        NekoResolvedModule resolved = resolveChildForRequire(parentPath, specifier);
        recordDependency(parentPath, resolved);
        return resolved.special() ? resolved.specifier() : resolved.id();
    }

    // ---- import.meta resolution: Referenced when NekoNativeEsmSourceRewriter generates replacement code ----

    @CalledByDynamicCode
    public String resolveImportMeta(String parentPath, String specifier) throws IOException {
        return resolveNativeImport(parentPath, specifier);
    }

    // ---- Caching and dependency management: JS bridge and Java calls ----

    @CalledByDynamicCode
    public void clearCache() {
        reloadCoordinator.clearAll();
        resolutionFiles.clear();
        modulePreparedKeys.clear();
        modulePaths.clear();
        clearSharedCachesForOwnType();
    }

    @CalledByDynamicCode
    public void clearRuntimeCache() {
        reloadCoordinator.clearRuntimeCache();
        clearSharedCachesForOwnType();
    }

    /** Clear this runtime owner's prepared/source-map/virtual-module entries for this context type. */
    private void clearSharedCachesForOwnType() {
        ScriptType type =
                ScriptContextRegistry.scriptTypeOf(context);
        preparationCache.clear(type);
    }

    /**
     * Path resolution consolidation point: Original resolver errors are wrapped as RESOLVE phase errors (owner Module
     * Resolution/Cache) while preserving the message text; already-wrapped phase errors are passed through.
     */
    private NekoResolvedModule resolveEntryPath(String entryPath) throws IOException {
        return resolveWithStage(null, entryPath, () -> resolver.resolveEntry(entryPath));
    }

    private NekoResolvedModule resolveChild(String parentPath, String specifier) throws IOException {
        return resolveWithStage(parentPath, specifier, () -> resolver.resolve(parentPath, specifier));
    }

    private NekoResolvedModule resolveChildForRequire(String parentPath, String specifier) throws IOException {
        return resolveWithStage(parentPath, specifier,
                () -> resolver.resolveForRequire(parentPath, specifier));
    }

    @FunctionalInterface
    private interface ResolutionCall {
        NekoResolvedModule resolve() throws IOException;
    }

    private NekoResolvedModule resolveWithStage(String parentPath, String specifier,
                                                 ResolutionCall resolution) throws IOException {
        try {
            return resolution.resolve();
        } catch (NekoModuleError staged) {
            throw staged;
        } catch (IOException failure) {
            throw NekoModuleError.resolve(parentPath, specifier, failure);
        }
    }

    @CalledByDynamicCode
    public List<String> affectedEntries(String modulePath) throws IOException {
        return dependencyGraph.affectedEntries(changedModuleId(modulePath));
    }

    @CalledByDynamicCode
    public void invalidateAffectedModules(String modulePath) throws IOException {
        invalidateModules(dependencyGraph.affectedModules(changedModuleId(modulePath)));
    }

    private String changedModuleId(String modulePath) throws IOException {
        // Removing a manifest or project file is itself a resolution change.
        try {
            String id = resolver.dependencyParent(modulePath);
            if (id != null && resolutionFiles.contains(id)) return id;
        } catch (IOException failure) {
            throw NekoModuleError.resolve(null, modulePath, failure);
        }
        return resolveEntryPath(modulePath).id();
    }

    @CalledByDynamicCode
    public void invalidateModuleTree(String modulePath) throws IOException {
        NekoResolvedModule resolved = resolveEntryPath(modulePath);
        // Keep the last linked graph until each module can replace its own edges. If
        // linking fails, repairing a shared export must still select all its importers.
        invalidateModules(dependencyGraph.dependencyModules(resolved.id()));
    }

    // ---- Native ESM import/export: Invoked by JS bridge __nekoNativeImport and code generated by NekoNativeEsmSourceRewriter ----

    @CalledByDynamicCode
    public Object nativeImport(String parentPath, String specifier) throws IOException {
        NekoResolvedModule resolved = resolveChild(parentPath, specifier);
        recordDependency(parentPath, resolved);
        return loadResolved(resolved);
    }

    @CalledByDynamicCode
    public CompletableFuture<?> nativeImportAsync(String parentPath, String specifier) throws IOException {
        NekoResolvedModule resolved = resolveChild(parentPath, specifier);
        recordDependency(parentPath, resolved);
        return loadResolvedAsync(resolved);
    }

    /// The rewriter already resolved and approved this virtual module. The guest
    /// receives an opaque filename, never an arbitrary source path to evaluate.
    @CalledByDynamicCode
    public Object deferredNamespace(String filename) throws IOException {
        return GraalDeferredNamespace.link(virtualModules.registeredUri(filename));
    }

    @CalledByDynamicCode
    public String resolveNativeImport(String parentPath, String specifier) throws IOException {
        return resolveNativeImport(parentPath, specifier, false);
    }

    @CalledByDynamicCode
    public String resolveNativeImport(String parentPath, String specifier, boolean requiresJson) throws IOException {
        try {
            if (!requiresJson && isResolvedNativeModuleUri(specifier)) {
                return specifier;
            }
            NekoResolvedModule resolved = resolveChild(parentPath, specifier);
            if (requiresJson && !resolved.json()) {
                throw new IOException("JSON import requires a JSON module: " + specifier);
            }
            recordDependency(parentPath, resolved);
            if (resolved.special()) return esmRewriter.specialModuleUri(resolved, null).toString();
            if (resolved.json()) return esmRewriter.syntheticJsonModuleUri(resolved, parentPath, specifier).toString();
            NekoPreparedModule prepared = prepare(resolved);
            if (prepared.mode() == NekoModuleMode.ESM) {
                // Link the full static subtree so every descendant participates in reload and diagnostics.
                esmLifecycle.beginEsmModule(resolved, prepared);
                return esmRewriter.registerModule(resolved.path(), resolved.id(), prepared).toString();
            }
            return esmRewriter.syntheticCjsModuleUri(resolved.id(), parentPath, specifier, prepared.cjsRecord().exportNames()).toString();
        } catch (NekoModuleError staged) {
            throw staged;
        } catch (IOException failure) {
            throw NekoModuleError.resolve(parentPath, specifier, failure);
        }
    }

    private void invalidateModules(List<String> moduleIds) {
        reloadCoordinator.invalidateModules(moduleIds);
        for (String moduleId : moduleIds) {
            modulePreparedKeys.remove(moduleId);
            Path path = modulePaths.get(moduleId);
            if (path != null) {
                preparationCache.invalidate(path);
            }
        }
    }

    private long revision(String moduleId) {
        return reloadCoordinator.revision(moduleId);
    }

    private Object loadResolved(NekoResolvedModule resolved) throws IOException {
        return loadResolvedSync(resolved, true);
    }

    private CompletableFuture<?> loadResolvedAsync(NekoResolvedModule resolved) throws IOException {
        if (resolved.special()) {
            return CompletableFuture.completedFuture(resolveSpecial(resolved.specifier()));
        }
        if (resolved.json()) {
            return CompletableFuture.completedFuture(loadJsonResolved(resolved));
        }

        return loadPreparedAsync(resolved, prepare(resolved));
    }

    private CompletableFuture<?> loadPreparedAsync(NekoResolvedModule resolved, NekoPreparedModule prepared) throws IOException {
        if (prepared.mode() == NekoModuleMode.ESM) {
            return loadEsmModuleAsync(resolved, prepared);
        }
        return CompletableFuture.completedFuture(loadScriptResolved(resolved, prepared));
    }

    private Object loadResolvedSync(NekoResolvedModule resolved, boolean rejectAsyncEsm) throws IOException {
        if (resolved.special()) {
            return resolveSpecial(resolved.specifier());
        }
        if (resolved.json()) {
            return loadJsonResolved(resolved);
        }

        return loadPreparedSync(resolved, prepare(resolved), rejectAsyncEsm);
    }

    private Object loadPreparedSync(NekoResolvedModule resolved, NekoPreparedModule prepared, boolean rejectAsyncEsm) throws IOException {
        if (prepared.mode() == NekoModuleMode.ESM) {
            if (rejectAsyncEsm && prepared.esmAst() != null && prepared.esmAst().topLevelAwait()) {
                throw asyncEsmRequireError(resolved);
            }
            return loadEsmModule(resolved, prepared);
        }
        return loadScriptResolved(resolved, prepared);
    }

    private Object loadJsonResolved(NekoResolvedModule resolved) throws IOException {
        String rawJson = preparationCache.prepareJson(resolved.path());
        String preparedKey = preparationCache.jsonExecutionKey(resolved.path(), rawJson);
        observeExecutionKey(resolved.id(), resolved.path(), preparedKey);
        ModuleState cached = moduleCache.get(resolved.id());
        if (cached != null && preparedKey.equals(cached.preparedKey())) {
            return cached.exports();
        }
        if (cached != null) moduleCache.remove(resolved.id());
        ModuleState module = newModuleState(resolved.id(), preparedKey);
        try {
            module.exports(parseJson(resolved.id(), rawJson));
            module.loaded(true);
            moduleCache.put(resolved.id(), new ModuleState(module.filename(), preparedKey, module.value()));
            return module.exports();
        } catch (IOException e) {
            moduleCache.remove(resolved.id());
            if (e instanceof NekoModuleError) {
                throw e;
            }
            throw NekoModuleError.cache(NekoModuleError.displayPath(resolved.path()),
                    "Failed to read JSON module: " + resolved.id(), e);
        } catch (RuntimeException failure) {
            moduleCache.remove(resolved.id());
            throw NekoModuleError.execute(resolved.id(), failure.getMessage(), failure);
        } catch (Error e) {
            moduleCache.remove(resolved.id());
            throw e;
        } catch (Throwable throwable) {
            moduleCache.remove(resolved.id());
            throw NekoModuleError.execute(resolved.id(), "Failed to load JSON module: " + resolved.id(), throwable);
        }
    }

    private Object loadScriptResolved(NekoResolvedModule resolved, NekoPreparedModule prepared) throws IOException {
        ModuleState cached = moduleCache.get(resolved.id());
        if (cached != null && prepared.cacheKey().equals(cached.preparedKey())) {
            return cached.exports();
        }
        if (cached != null) moduleCache.remove(resolved.id());
        ModuleState module = newModuleState(resolved.id(), prepared.cacheKey());
        var previous = dependencyGraph.detachDependencies(resolved.id());
        // Cache before execution so cyclic require calls see partial exports.
        moduleCache.put(resolved.id(), module);
        boolean completed = false;
        try {
            executeScriptModule(resolved, module, prepared);
            module.loaded(true);
            Object exports = module.exports();
            completed = true;
            return exports;
        } catch (IOException | Error e) {
            throw e;
        } catch (RuntimeException failure) {
            throw NekoModuleError.execute(resolved.id(), failure.getMessage(), failure);
        } catch (Throwable throwable) {
            throw NekoModuleError.execute(resolved.id(), "Failed to load module: " + resolved.id(), throwable);
        } finally {
            if (!completed) {
                moduleCache.remove(resolved.id());
                // A missing file can fail resolution before require records its edge.
                // Keep both previous and newly observed imports until execution succeeds.
                for (String child : previous) dependencyGraph.recordDependency(resolved.id(), child);
            }
        }
    }

    private ModuleState newModuleState(String filename) throws IOException {
        return newModuleState(filename, "");
    }

    private ModuleState newModuleState(String filename, String preparedKey) throws IOException {
        if (moduleFactory == null || !moduleFactory.canExecute()) {
            throw NekoModuleError.execute(filename, "NekoJS script module factory is unavailable.", null);
        }
        try {
            return new ModuleState(filename, preparedKey, moduleFactory.execute(filename));
        } catch (RuntimeException failure) {
            throw NekoModuleError.execute(filename, failure.getMessage(), failure);
        }
    }

    private Object parseJson(String moduleId, String rawJson) throws IOException {
        if (jsonParser == null || !jsonParser.canExecute()) {
            throw NekoModuleError.execute(moduleId, "JSON parser is unavailable for NekoJS script loader.", null);
        }
        return jsonParser.execute(rawJson);
    }

    private void executeScriptModule(NekoResolvedModule resolved, ModuleState module, NekoPreparedModule prepared) throws IOException {
        if (executor == null || !executor.canExecute()) {
            throw NekoModuleError.execute(resolved.id(), "NekoJS script module executor is unavailable.", null);
        }
        ProxyExecutable require = args -> {
            String specifier = args.length == 0 ? "" : args[0].asString();
            return requireUnchecked(resolved.id(), specifier);
        };
        ProxyExecutable resolve = args -> {
            String specifier = args.length == 0 ? "" : args[0].asString();
            return resolveToStringUnchecked(resolved.id(), specifier);
        };
        try {
            // Preserve the physical origin in callback SourceSections; guest sourceURL labels are not authority.
            // A hashbang is only legal at byte zero. Inside the CommonJS function wrapper
            // convert it to a same-width comment so all source coordinates remain valid.
            String body = prepared.code();
            if (body.startsWith("#!")) body = "//" + body.substring(2);
            Source authored = Source.newBuilder("js",
                    "(function anonymous(exports,require,module,__filename,__dirname\n) {\n" + body + "\n})", resolved.id())
                    .uri(resolved.path().toAbsolutePath().normalize().toUri()).build();
            Value compiled = context.eval(authored);
            executor.execute(module.value(), require, resolve, resolved.id(), resolved.dirname(), body, compiled);
        } catch (RuntimeException failure) {
            NekoModuleError nested = findStagedError(failure);
            if (nested != null) {
                throw nested;
            }
            IOException enriched = withSyntaxLocation(resolved, prepared, failure);
            if (enriched instanceof NekoEsmLinkException syntaxDiagnostic) {
                // Syntax diagnostics refer to generated code. Map them back to the authored source.
                var diagnostic = syntaxDiagnostic.diagnostic();
                var authored = preparationCache.artifactPositions(resolved.path(), prepared)
                        .map(diagnostic.line(), diagnostic.column());
                boolean known = authored.path != null && authored.line > 0;
                throw NekoModuleError.prepare(known ? authoredPath(authored.path) : prepared.sourcePath(),
                        prepared.languageId(), prepared.mode(), known ? authored.line : -1,
                        known ? Math.max(1, authored.column) : -1, syntaxDiagnostic.getMessage(), syntaxDiagnostic);
            }
            throw executionError(resolved, prepared, failure, cjsBodyLineOffset);
        }
    }

    /** Turns the failure from the guest into one diagnostic that carries the authored location and identity. */
    private NekoModuleError executionError(NekoResolvedModule resolved, NekoPreparedModule prepared,
                                            RuntimeException failure) {
        return executionError(resolved, prepared, failure, 0);
    }

    /// @param generatedLineOffset lines prepended by the CommonJS wrapper, or `0` for unwrapped code
    private NekoModuleError executionError(NekoResolvedModule resolved, NekoPreparedModule prepared,
                                            RuntimeException failure, int generatedLineOffset) {
        NekoModuleError staged = findStagedError(failure);
        if (staged != null) {
            // Keep the failing module's stage and location rather than attributing it to the wrapper.
            return staged;
        }
        String sourcePath = prepared.sourcePath();
        String moduleId = resolved.id();
        int line = -1;
        int column = -1;
        PolyglotException guest = findPolyglotException(failure);
        SourceSection location = guest == null ? null
                : sourceLocation(guest, resolved.id(), prepared, resolved, generatedLineOffset);
        if (location != null) {
            line = Math.max(-1, location.getStartLine() - generatedLineOffset);
            column = location.getStartColumn();
            SourceMapRegistry.OriginalPosition mapped = mappedPosition(
                    location.getSource().getPath(), prepared, resolved, line, column);
            if (mapped != null) {
                sourcePath = authoredPath(mapped.path);
                moduleId = sourcePath;
                line = mapped.line;
                column = mapped.column;
            } else {
                String displayPath = displayNameOf(location.getSource().getPath());
                if (displayPath != null && !displayPath.isBlank() && !displayPath.equals(resolved.id())) {
                    sourcePath = authoredPath(displayPath);
                    moduleId = sourcePath;
                } else if (sourcePath == null || sourcePath.isBlank()) {
                    sourcePath = displayPath;
                }
            }
        }
        if (line < 0) {
            StackTraceMapper.StackLocation stackLocation = StackTraceMapper.firstScriptLocation(failure.getMessage());
            if (stackLocation != null) {
                line = stackLocation.line() - generatedLineOffset;
                column = stackLocation.column();
                if (line <= 0) {
                    line = -1;
                }
                SourceMapRegistry.OriginalPosition mapped = line < 0 ? null : mappedPosition(
                        stackLocation.path(), prepared, resolved, line, column);
                if (mapped != null) {
                    sourcePath = authoredPath(mapped.path);
                    moduleId = sourcePath;
                    line = mapped.line;
                    column = mapped.column;
                } else if (generatedLineOffset > 0) {
                    // Without a map, the unwrapped line refers only to prepared code.
                    line = -1;
                    column = -1;
                } else {
                    String displayPath = displayNameOf(stackLocation.path());
                    if (displayPath != null && !displayPath.isBlank()) {
                        sourcePath = authoredPath(displayPath);
                        moduleId = sourcePath;
                    }
                }
            }
        }
        sourcePath = authoredModuleId(sourcePath);
        if (moduleId != null) {
            moduleId = authoredModuleId(moduleId);
        }
        return NekoModuleError.execute(moduleId, sourcePath, line, column,
                failure.getMessage(), failure);
    }

    /**
     * Resolve a generated position onto authored coordinates. The generated path may be a virtual
     * module path, a {@code <function>} placeholder for a wrapped CommonJS body, or the authored path
     * itself; the prepared module is the authoritative fallback because the map was published for it.
     */
    private SourceMapRegistry.OriginalPosition mappedPosition(String generatedPath, NekoPreparedModule prepared,
                                                              NekoResolvedModule resolved, int line, int column) {
        if (line <= 0) {
            return null;
        }
        SourceMapRegistry maps = preparationCache.sourceMaps();
        // Rewritten ES modules have their own source maps. Try the virtual path before its display path.
        List<String> candidates = new ArrayList<>();
        if (isScriptLocation(generatedPath)) {
            candidates.add(generatedPath);
            String displayPath = virtualModules.displayPath(generatedPath);
            if (displayPath != null && !displayPath.isBlank()) {
                candidates.add(displayPath);
            }
        }
        if (candidates.isEmpty()) {
            // The guest reported a placeholder path (<function>, <builtin>, Unnamed): the position
            // indexes the prepared module body, so its own published map is the authority.
            if (prepared != null && prepared.sourcePath() != null) {
                candidates.add(prepared.sourcePath());
            }
            if (resolved != null && resolved.id() != null) {
                candidates.add(resolved.id());
            }
        }
        for (String candidate : candidates) {
            SourceMapRegistry.OriginalPosition mapped = maps.getMappedPosition(candidate, line, column);
            if (mapped.path != null && !mapped.path.isBlank()) {
                return mapped;
            }
        }
        return null;
    }

    /**
     * Whether a reported path can own a source map: a real file path carries an extension, while
     * Graal placeholders ({@code <function>}, {@code <builtin>}, {@code Unnamed}) do not.
     */
    private static boolean isScriptLocation(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalized = path.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String fileName = slash < 0 ? normalized : normalized.substring(slash + 1);
        return fileName.indexOf('.') > 0;
    }

    private String displayNameOf(String generatedPath) {
        if (generatedPath == null || generatedPath.isBlank()) {
            return generatedPath;
        }
        String displayPath = virtualModules.displayPath(generatedPath);
        return displayPath == null || displayPath.isBlank() ? generatedPath : displayPath;
    }

    /**
     * Authored module identity: strips the synthetic virtual-module suffixes the ESM rewriter adds
     * ({@code #cjs-interop…}, {@code #dynamic}) so a failure inside an imported CJS/JSON child is
     * attributed to the real authored module instead of the generated interop id.
     */
    private static String authoredModuleId(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        int hash = text.indexOf('#');
        return authoredPath(hash < 0 ? text : text.substring(0, hash));
    }

    private static String authoredPath(String text) {
        if (text == null || text.isBlank()) return text;
        String normalized = text.replace('\\', '/');
        try {
            String authored = ScriptPathProvider.authoredPathText(normalized, Path.of("").getFileSystem());
            return authored == null ? normalized : authored;
        } catch (RuntimeException ignored) {
            return normalized;
        }
    }

    /// Prefers a mapped guest frame in another module, then the first mapped frame.
    /// If none maps, keep the reported location or the first available guest location.
    /// This skips generated helpers when a deeper frame identifies the authored source.
    private SourceSection sourceLocation(PolyglotException failure, String moduleId,
                                          NekoPreparedModule prepared, NekoResolvedModule resolved,
                                          int generatedLineOffset) {
        SourceSection fallback = failure.getSourceLocation();
        SourceSection firstMapped = null;
        for (PolyglotException.StackFrame frame : failure.getPolyglotStackTrace()) {
            if (!frame.isGuestFrame() || frame.getSourceLocation() == null) {
                continue;
            }
            SourceSection candidate = frame.getSourceLocation();
            if (fallback == null) {
                fallback = candidate;
            }
            if (!mapsToAuthoredSource(candidate, prepared, resolved, generatedLineOffset)) {
                continue;
            }
            String generatedPath = candidate.getSource().getPath();
            String displayPath = virtualModules.displayPath(generatedPath);
            if (displayPath != null && !displayPath.equals(moduleId)) {
                return candidate;
            }
            if (firstMapped == null) {
                firstMapped = candidate;
            }
        }
        return firstMapped == null ? fallback : firstMapped;
    }

    /** Whether this guest frame resolves onto an authored position for the prepared module. */
    private boolean mapsToAuthoredSource(SourceSection candidate, NekoPreparedModule prepared,
                                          NekoResolvedModule resolved, int generatedLineOffset) {
        int line = candidate.getStartLine() - generatedLineOffset;
        if (line <= 0) {
            return false;
        }
        SourceMapRegistry.OriginalPosition mapped = mappedPosition(
                candidate.getSource().getPath(), prepared, resolved, line, candidate.getStartColumn());
        return mapped != null && mapped.path != null && !mapped.path.isBlank();
    }

    private static PolyglotException findPolyglotException(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof PolyglotException polyglot) {
                return polyglot;
            }
        }
        return null;
    }

    private static NekoModuleError findStagedError(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof NekoModuleError staged) {
                return staged;
            }
            if (current instanceof PolyglotException polyglot && polyglot.isHostException()) {
                // A require callback can wrap a checked loader error before Graal exposes it.
                Throwable host = polyglot.asHostException();
                if (host != current) return findStagedError(host);
            }
        }
        return null;
    }

    /// Reparse a CommonJS module without its function wrapper to locate syntax errors
    /// in the prepared code. These coordinates may still need source mapping.
    /// Return `null` to preserve an existing diagnostic or if no position can be recovered.
    private IOException withSyntaxLocation(NekoResolvedModule resolved, NekoPreparedModule prepared, RuntimeException failure) {
        if (resolved.special() || hasEsmDiagnostic(failure)) {
            return null;
        }
        PolyglotException syntaxError = findSyntaxError(failure);
        if (syntaxError == null) {
            return null;
        }
        Source source;
        try {
            source = Source.newBuilder("js", prepared.code(), resolved.id())
                    .uri(resolved.path().toAbsolutePath().normalize().toUri())
                    .build();
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
        try {
            context.parse(source);
        } catch (PolyglotException parseError) {
            SourceSection location = parseError.getSourceLocation();
            if (location == null) {
                return null;
            }
            NekoEsmLinkException enriched = new NekoEsmLinkException(new NekoEsmDiagnostic(
                    resolved.path(),
                    new NekoEsmSpan(location.getCharIndex(), location.getCharIndex() + location.getCharLength()),
                    location.getStartLine(), location.getStartColumn(),
                    syntaxError.getMessage()));
            enriched.initCause(failure);
            return enriched;
        } catch (RuntimeException ignored) {
            return null;
        }
        // Top-level script and function body syntax differ. A successful reparse does not clear the error.
        return null;
    }

    private static boolean hasEsmDiagnostic(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof NekoEsmLinkException) {
                return true;
            }
        }
        return false;
    }

    private static PolyglotException findSyntaxError(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof PolyglotException polyglotException && polyglotException.isSyntaxError()) {
                return polyglotException;
            }
        }
        return null;
    }

    private Object loadEsmModule(NekoResolvedModule resolved, NekoPreparedModule prepared) throws IOException {
        try {
            return esmLifecycle.loadEsmModule(resolved, prepared);
        } catch (NekoModuleError staged) {
            throw staged;
        } catch (NekoEsmLinkException linkFailure) {
            throw NekoModuleError.link(linkFailure);
        } catch (IOException failure) {
            throw nestedOrExecute(resolved, prepared, failure);
        } catch (RuntimeException failure) {
            throw nestedOrExecute(resolved, prepared, failure);
        }
    }

    /**
     * Prefer the staged failure of the module that actually failed. A wrapper module (native ESM
     * entry, synthetic interop, dynamic-import bridge) must not claim a child's failure as its own.
     */
    private NekoModuleError nestedOrExecute(NekoResolvedModule resolved, NekoPreparedModule prepared,
                                             Throwable failure) {
        NekoModuleError nested = differentModuleFailure(failure, resolved.id());
        if (nested != null) {
            return nested;
        }
        if (failure instanceof RuntimeException runtime) {
            return executionError(resolved, prepared, runtime);
        }
        return NekoModuleError.execute(resolved.id(), failure.getMessage(), failure);
    }

    /** Staged failure of a different module, or {@code null} when there is none or it is unattributed. */
    private static NekoModuleError differentModuleFailure(Throwable failure, String moduleId) {
        NekoModuleError staged = findStagedError(failure);
        return staged != null && staged.moduleId() != null && !staged.moduleId().equals(moduleId)
                ? staged : null;
    }

    private CompletableFuture<Value> loadEsmModuleAsync(NekoResolvedModule resolved, NekoPreparedModule prepared) throws IOException {
        try {
            return esmLifecycle.loadEsmModuleAsync(resolved, prepared).handle((namespace, failure) -> {
                if (failure == null) {
                    return namespace;
                }
                Throwable cause = failure;
                while (cause instanceof CompletionException && cause.getCause() != null) {
                    cause = cause.getCause();
                }
                // Preserve the failing child's stage, module ID and location.
                NekoModuleError nested = differentModuleFailure(cause, resolved.id());
                if (nested != null) {
                    throw new CompletionException(nested);
                }
                if (cause instanceof NekoEsmLinkException linkFailure) {
                    throw new CompletionException(NekoModuleError.link(linkFailure));
                }
                RuntimeException runtimeFailure = cause instanceof RuntimeException runtime
                        ? runtime : new RuntimeException(cause);
                throw new CompletionException(executionError(resolved, prepared, runtimeFailure));
            });
        } catch (NekoModuleError staged) {
            throw staged;
        } catch (NekoEsmLinkException linkFailure) {
            throw NekoModuleError.link(linkFailure);
        } catch (IOException failure) {
            throw nestedOrExecute(resolved, prepared, failure);
        } catch (RuntimeException failure) {
            throw nestedOrExecute(resolved, prepared, failure);
        }
    }

    private NekoPreparedModule prepareEntry(NekoResolvedModule resolved) throws IOException {
        NekoPreparedModule prepared = preparationCache.prepareEntry(resolved.path());
        observePrepared(resolved.id(), resolved.path(), prepared);
        return prepared;
    }

    private NekoPreparedModule prepare(NekoResolvedModule resolved) throws IOException {
        NekoPreparedModule prepared = preparationCache.prepare(resolved.path());
        observePrepared(resolved.id(), resolved.path(), prepared);
        return prepared;
    }

    private void observePrepared(String moduleId, Path path, NekoPreparedModule prepared) {
        observeExecutionKey(moduleId, path, prepared.cacheKey());
    }

    private void observePreparedCacheEntry(Path path, String executionKey) {
        String moduleId = moduleIdForPath(path);
        Path knownPath = modulePaths.putIfAbsent(moduleId, path);
        observeExecutionKey(moduleId, knownPath == null ? path : knownPath, executionKey);
    }

    private String moduleIdForPath(Path path) {
        try {
            return preparationCache.sourceMaps().root().relativize(path)
                    .toString().replace('\\', '/');
        } catch (Exception ignored) {
            return path.toAbsolutePath().normalize().toString().replace('\\', '/');
        }
    }

    private void observeExecutionKey(String moduleId, Path path, String executionKey) {
        modulePaths.put(moduleId, path);
        String previous = modulePreparedKeys.put(moduleId, executionKey);
        if (previous != null && !previous.equals(executionKey)) {
            reloadCoordinator.invalidateModules(List.of(moduleId));
            List<String> dependents = dependencyGraph.affectedModules(moduleId).stream()
                    .filter(id -> !id.equals(moduleId))
                    .toList();
            if (!dependents.isEmpty()) {
                invalidateModules(dependents);
            }
        }
    }

    /// Resolution files pass through exactly the same trust and content checks as
    /// imported JSON. A missing manifest or project file also has a distinct state.
    private String readResolutionFile(Path path) throws IOException {
        String id = moduleIdForPath(path);
        resolutionFiles.add(id);
        if (!Files.isRegularFile(path)) {
            observeExecutionKey(id, path, "absent");
            return null;
        }
        if (!path.equals(path.toRealPath())) {
            throw new IOException("[NEKO-1039] Resolution file changed target: " + path);
        }
        return preparationCache.prepareJson(path);
    }

    /// Refresh known dependencies before an entry cache hit can hide a changed child module.
    private void refreshPreparedExecutionTree(String entryId) throws IOException {
        // Invalidated entries will execute from source. Their old dependencies may
        // have been deleted at the same time as the imports that referenced them.
        if (!modulePreparedKeys.containsKey(entryId)) return;
        List<String> dependencies = dependencyGraph.dependencyModules(entryId);
        // Switching a manifest can remove a formerly reachable target at the same
        // time. Refresh the routing inputs before visiting any old target paths.
        for (String moduleId : dependencies) {
            if (resolutionFiles.contains(moduleId)) {
                readResolutionFile(modulePaths.get(moduleId));
                if (!modulePreparedKeys.containsKey(entryId)) return;
            }
        }
        for (String moduleId : dependencies) {
            if (moduleId.equals(entryId) || resolutionFiles.contains(moduleId)) continue;
            Path path = modulePaths.get(moduleId);
            if (path != null) {
                String fileName = path.getFileName() == null ? "" : path.getFileName().toString();
                if (fileName.toLowerCase(Locale.ROOT).endsWith(".json")) {
                    observeExecutionKey(moduleId, path,
                            preparationCache.jsonExecutionKey(path, preparationCache.prepareJson(path)));
                } else {
                    NekoPreparedModule prepared = preparationCache.prepare(path);
                    observePrepared(moduleId, path, prepared);
                }
            }
        }
    }

    private IOException asyncEsmRequireError(NekoResolvedModule resolved) {
        return NekoModuleError.execute(resolved.id(),
                "Cannot require async ESM module with top-level await: " + resolved.id() + ". Use import() instead.", null);
    }

    /// Only the exception that crossed this promise boundary belongs to the failing import.
    private Throwable toThrowable(Value failure) {
        if (failure == null || failure.isNull()) return new RuntimeException("null");
        if (failure.isHostObject() && failure.asHostObject() instanceof Throwable cause) return cause;
        return new RuntimeException(errorText(failure));
    }

    private String errorText(Value value) {
        String stack = stringMember(value, "stack");
        if (stack != null && !stack.isBlank()) {
            return stackTraceMapper.mapStackText(stack);
        }
        String message = stringMember(value, "message");
        if (message != null && !message.isBlank()) {
            String name = stringMember(value, "name");
            return name == null || name.isBlank() || message.startsWith(name + ":") ? message : name + ": " + message;
        }
        return value.toString();
    }

    private String stringMember(Value value, String member) {
        if (value == null || !value.hasMembers() || !value.hasMember(member)) {
            return null;
        }
        try {
            Value memberValue = value.getMember(member);
            if (memberValue == null || memberValue.isNull()) {
                return null;
            }
            return memberValue.isString() ? memberValue.asString() : memberValue.toString();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void recordDependency(String parentPath, NekoResolvedModule child) throws IOException {
        if (child == null || child.special()) return;
        dependencyGraph.recordResolution(resolver.dependencyParent(parentPath), child);
    }

    private Object requireUnchecked(String parentPath, String specifier) {
        try {
            return requireFrom(parentPath, specifier);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private Object resolveToStringUnchecked(String parentPath, String specifier) {
        try {
            return resolveToString(parentPath, specifier);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private boolean isResolvedNativeModuleUri(String specifier) {
        return specifier != null && specifier.startsWith("file:") && specifier.contains("/.native_esm_modules/");
    }

    private Object resolveSpecial(String specifier) throws IOException {
        if (specialResolver == null || !specialResolver.canExecute()) {
            throw new NekoModuleError(NekoModuleError.Stage.RESOLVE, NekoModuleError.OWNER_RESOLUTION_CACHE,
                    null, specifier, "NekoJS special module resolver is unavailable: " + specifier);
        }
        return specialResolver.execute(specifier).as(Object.class);
    }

}
