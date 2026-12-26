package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.error.ErrorTracker;
import com.tkisor.nekojs.core.error.ScriptDiagnosticRecord;
import com.tkisor.nekojs.core.error.ScriptError;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.module.NekoRuntimeTrustContext;
import com.tkisor.nekojs.script.FileReloadResult;
import com.tkisor.nekojs.script.ScriptEnvironmentFactory;
import com.tkisor.nekojs.script.ScriptManager;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.authoring.AuthoringControlHost;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.ScriptEventRegistrar;
import com.tkisor.nekojs.api.event.ScriptEvents;
import com.tkisor.nekojs.api.testing.TestRunReport;
import com.tkisor.nekojs.authoring.AuthoringRuntime;
import com.tkisor.nekojs.bindings.static_access.TestJS;
import com.tkisor.nekojs.core.ScriptLocator;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.mixin.MixinRuntime;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.pack.PackActivationCoordinator;
import com.tkisor.nekojs.core.pack.PackExecutionPlan;
import com.tkisor.nekojs.core.pack.PackRuntimeView;
import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.core.pack.PackToolResult;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.core.pack.tool.PackTools;
import com.tkisor.nekojs.core.state.GlobalStateStores;
import com.tkisor.nekojs.core.ui.BuiltinUiRuntime;
import com.tkisor.nekojs.probe.ProbeBackendSelector;
import com.tkisor.nekojs.probe.ProbeCoordinator;
import graal.graalvm.polyglot.Value;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/// Owns the runtime for a platform entry point. Keep this root at lifecycle boundaries such as
/// {@link #reload(ScriptType)}, {@link #reloadFile(ScriptType, Path)}, {@link #runTests()} and
/// {@link #errors()}; pass narrower dependencies to other code.
///
/// {@link #close()} shuts down mixins and packs before script managers, then clears listeners
/// and releases resources, caches, state and domain collectors.
public final class NekoRuntimeRoot implements AutoCloseable {

    private final NekoCoreContext core;
    private final IPluginRuntime pluginRuntime;
    private final ProbeBackendSelector probeBackends;
    private final ScriptEventBridge eventBridge;
    private final ScriptPropertyRegistry scriptProperties;
    private final ScriptEnvironmentFactory environmentFactory;
    private final Map<ScriptType, ScriptManager> scriptManagers;
    private final ResourceTracker resources;
    private boolean authoringInitialized;
    private volatile boolean authoringStopping;
    private volatile TestRunReport latestTestRunReport;
    private volatile AuthoringRuntime authoringRuntime;
    private BuiltinUiRuntime builtinUi;
    /// Shared with the sandbox factory. Managers clear entries by {@link ScriptType}; only
    /// {@link #closeSilently()} releases the entire cache.
    private final NekoModulePipelineCache preparationCache;
    private final NekoTrustContext trustContext;
    private final PackActivationCoordinator packs;
    private volatile boolean packClosePending;
    private volatile boolean closed;
    private final AtomicBoolean closeInProgress = new AtomicBoolean();
    /// One store per {@link ScriptType} plus an explicit shared store. They survive reloads,
    /// server stops and world changes until {@link #closeSilently()}. Closing a generation
    /// invalidates only its guest values.
    private final GlobalStateStores globalState =
            new GlobalStateStores();
    /// Each {@link ScriptManager} sees later registrations through this shared list. During
    /// `DOMAIN_PLAN` the reload owner reads it inside the reload critical section.
    private final List<CandidateDomainCollector> domainCollectors =
            new CopyOnWriteArrayList<>();

    /// Use the same prepared module cache as the sandbox factory.
    public NekoRuntimeRoot(
            NekoCoreContext core,
            IPluginRuntime pluginRuntime,
            ScriptEventBridge eventBridge,
            ScriptPropertyRegistry scriptProperties,
            NekoSandboxFactory sandboxFactory,
            NekoModulePipelineCache preparationCache
    ) {
        this(core, pluginRuntime, eventBridge, scriptProperties, sandboxFactory, preparationCache,
                NekoTrustContext.local());
    }

    public NekoRuntimeRoot(
            NekoCoreContext core,
            IPluginRuntime pluginRuntime,
            ScriptEventBridge eventBridge,
            ScriptPropertyRegistry scriptProperties,
            NekoSandboxFactory sandboxFactory,
            NekoModulePipelineCache preparationCache,
            NekoTrustContext trustContext
    ) {
        this(core, pluginRuntime, eventBridge, scriptProperties, sandboxFactory, preparationCache, trustContext, null);
    }

    NekoRuntimeRoot(
            NekoCoreContext core,
            IPluginRuntime pluginRuntime,
            ScriptEventBridge eventBridge,
            ScriptPropertyRegistry scriptProperties,
            NekoSandboxFactory sandboxFactory,
            NekoModulePipelineCache preparationCache,
            NekoTrustContext trustContext,
            ProbeBackendSelector probeBackends
    ) {
        Objects.requireNonNull(sandboxFactory, "sandboxFactory");
        Objects.requireNonNull(preparationCache, "preparationCache");
        if (!preparationCache.isRootOwner()) {
            throw new IllegalArgumentException("NekoRuntimeRoot requires a root preparation cache, not a child session");
        }
        if (!sandboxFactory.usesPreparationCache(preparationCache)) {
            throw new IllegalArgumentException("NekoRuntimeRoot and NekoSandboxFactory must share the same preparation cache");
        }
        this.core = core;
        this.pluginRuntime = pluginRuntime;
        this.probeBackends = probeBackends;
        this.mixins = new MixinRuntime(trustContext, getClass().getClassLoader());
        this.eventBridge = mixins.wrap(eventBridge);
        this.scriptProperties = scriptProperties;
        this.environmentFactory = new ScriptEnvironmentFactory(this.eventBridge, pluginRuntime, sandboxFactory, globalState);
        this.scriptManagers = Collections.synchronizedMap(new EnumMap<>(ScriptType.class));
        this.resources = new ResourceTracker();
        this.preparationCache = preparationCache;
        this.trustContext = trustContext;
        this.packs = new PackActivationCoordinator(this::createPackManager,
                this::scriptManagerOf, type -> ScriptLocator.discover(type, scriptProperties, preparationCache.filePolicy()),
                this.eventBridge, pluginRuntime, domainCollectors);
    }

    private final MixinRuntime mixins;

    public MixinRuntime mixins() { return mixins; }

    public ProbeBackendSelector probeBackends() {
        return probeBackends != null ? probeBackends : ProbeBackendSelector.legacy();
    }

    /** Starts optional authoring access once; ordinary script reloads retain the same root-owned service. */
    public synchronized void initializeAuthoring() {
        if (authoringInitialized || closed || authoringStopping) return;
        authoringInitialized = true;
        try {
            var runtime = AuthoringRuntime.open(
                    NekoJSPaths.get(), ProbeCoordinator.config());
            if (closed || authoringStopping) {
                closeQuietly(runtime);
                return;
            }
            runtime.installDiagnostics(() -> errors().records(), this::latestTestRunReport);
            resources.track("authoring", runtime);
            if (closed || authoringStopping) {
                closeQuietly(runtime);
                return;
            }
            authoringRuntime = runtime;
        } catch (IOException | RuntimeException | LinkageError failure) {
            NekoJS.LOGGER.warn("[NEKO-1019] Authoring initialization failed; game startup continues", failure);
        }
    }

    /** Opens bundled diagnostic UI without joining a user CLIENT reload transaction. */
    public synchronized BuiltinUiRuntime.Session openBuiltinUiSession(
            Consumer<Runnable> ownerQueue) {
        if (closed || authoringStopping) throw new IllegalStateException("[NEKO-7015] Runtime shutdown rejected built-in UI creation");
        if (builtinUi == null) {
            var created = environmentFactory.createBuiltinUiRuntime();
            if (closed || authoringStopping) {
                closeQuietly(created);
                throw new IllegalStateException("[NEKO-7015] Runtime shutdown rejected built-in UI creation");
            }
            resources.track("builtin-ui", created);
            if (closed || authoringStopping) {
                closeQuietly(created);
                throw new IllegalStateException("[NEKO-7015] Runtime shutdown rejected built-in UI creation");
            }
            builtinUi = created;
        }
        return builtinUi.open(ownerQueue);
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Throwable ignored) {
        }
    }

    /** Binds the platform live adapter only when optional authoring initialization succeeded. */
    public void installAuthoringControlHost(AuthoringControlHost host) {
        var runtime = authoringRuntime;
        if (runtime != null && !authoringStopping) runtime.installHost(host);
    }

    /** Invalidates owner-thread callbacks before script teardown starts. */
    public boolean isAuthoringControlActive() { return !authoringStopping; }

    /** Prepared cache for this root, for lifecycle diagnosis within the same package; reload/invalidation goes through each manager entry point. */
    NekoModulePipelineCache preparationCache() {
        return preparationCache;
    }

    int preparedModuleCountForDiagnostics() {
        return preparationCache.preparedEntryCount();
    }

    /** Pack activation owner injects verified remote sources and their protected cache root. */
    public void authorizeRemoteSources(Collection<NekoTrustContext.RemoteSource> sources,
                                       Path remoteRoot) {
        if (!(trustContext instanceof NekoRuntimeTrustContext runtimeTrust)) {
            throw new IllegalStateException("Runtime was assembled without a mutable trust context");
        }
        runtimeTrust.authorizeRemoteSources(sources, remoteRoot);
    }

    /** Connection teardown revokes credentials while retaining protection for the cache root. */
    public void revokeRemoteSources(Path remoteRoot) {
        try {
            if (trustContext instanceof NekoRuntimeTrustContext runtimeTrust) {
                runtimeTrust.revokeRemoteSources(remoteRoot);
            }
            try {
                packs.sourcesRevoked(ScriptPackScope.SERVER_CACHE);
            } finally {
                globalState.releasePackScope("SERVER_CACHE");
            }
        } finally { if (packClosePending && !packs.isOwnerOperation()) closeSilently(); }
    }

    /// Returns this root's per-type and shared state stores.
    public GlobalStateStores globalState() {
        return globalState;
    }

    /// Registers a collector during platform assembly. The root owns its lifecycle and rejects
    /// duplicate registrations of the same collector.
    public void registerDomainCollector(CandidateDomainCollector collector) {
        if (collector == null) throw new NullPointerException("collector");
        if (domainCollectors.contains(collector)) {
            throw new IllegalStateException("domain collector '" + collector.domain() + "' already registered");
        }
        domainCollectors.add(collector);
    }

    /** Registered candidate domain collectors, as a read-only view for diagnosis and tests. */
    public List<CandidateDomainCollector> domainCollectors() {
        return List.copyOf(domainCollectors);
    }

    /** Find a collector by domain identifier (platform-side entry point: server startup collection, etc.; returns null if not found). */
    public CandidateDomainCollector domainCollector(String domain) {
        for (var collector : domainCollectors) {
            if (collector.domain().equals(domain)) return collector;
        }
        return null;
    }

    /** Returns the registered {@link ScriptManager} for {@code type}, throwing if absent. */
    public ScriptManager scriptManagerOf(ScriptType type) {
        ScriptManager manager = scriptManagers.get(type);
        if (manager == null) {
            throw new IllegalStateException("No ScriptManager registered for " + type);
        }
        return manager;
    }

    /** Returns the registered {@link ScriptManager} for {@code type}, or {@code null} if absent. */
    public ScriptManager scriptManagerOrNull(ScriptType type) {
        return scriptManagers.get(type);
    }

    /** Reports type availability without creating a manager or exposing its implementation. */
    public boolean hasScriptType(ScriptType type) {
        return scriptManagers.containsKey(type);
    }

    /** Completed active entry outcomes; querying an absent type does not initialize it. */
    public PackRuntimeView packRuntimeView(ScriptType type) {
        ScriptManager manager = scriptManagers.get(type);
        var previous = manager == null ? new PackRuntimeView(type, 0, false, List.of())
                : manager.packRuntimeView();
        List<PackScriptView> entries = new ArrayList<>(previous.entries());
        entries.addAll(packs.entryViews(type));
        return new PackRuntimeView(type, previous.generation(), previous.activeFailed(), entries);
    }

    /** Plans the current sources without evaluating entries or altering the active generation. */
    public PackExecutionPlan packExecutionPlan(ScriptType type) {
        return scriptManagerOf(type).packExecutionPlan();
    }

    /** Returns whether the active generation for {@code type} was terminated and isolated. */
    public boolean isActiveFailed(ScriptType type) {
        ScriptManager manager = scriptManagers.get(type);
        return manager != null && manager.isActiveFailed();
    }

    /** Creates, wires, and registers a {@link ScriptManager} for {@code type}. */
    public ScriptManager createScriptManager(ScriptType type) {
        ScriptManager[] owner = new ScriptManager[1];
        ScriptEventBridge partition = new ScriptEventBridge() {
            public boolean requiresTransactionalLoad(ScriptType scriptType) { return eventBridge.requiresTransactionalLoad(scriptType); }
            public void bindEvents(Value bindings, ScriptType scriptType) { eventBridge.bindEvents(bindings, scriptType); }
            public void clearListeners(ScriptType scriptType) {
                if (!packs.managesListeners(scriptType)) { eventBridge.clearListeners(scriptType); return; }
                var context = owner[0] == null ? null : owner[0].activeContextForPackOwner();
                if (context != null) eventBridge.preparePackListeners(scriptType, List.of(), Set.of(context)).finish();
            }
            public ListenerBatch prepareCandidateListeners(ScriptType scriptType,
                    List<EventBusJS.PendingListener> pending) {
                if (!packs.managesListeners(scriptType)) return eventBridge.prepareCandidateListeners(scriptType, pending);
                var context = owner[0].activeContextForPackOwner();
                return eventBridge.preparePackListeners(scriptType, pending, context == null ? Set.of() : Set.of(context));
            }
            public void clearListeners(ScriptType scriptType, String scriptId) { eventBridge.clearListeners(scriptType, scriptId); }
            public void clearListenersByPrefix(ScriptType scriptType, String prefix) { eventBridge.clearListenersByPrefix(scriptType, prefix); }
            public ScriptEventRegistrar scriptEventRegistrar() { return eventBridge.scriptEventRegistrar(); }
        };
        ScriptManager manager = new ScriptManager(type, partition, pluginRuntime, scriptProperties, core.errorTracker(), NekoJSPaths.get(), core.sandboxConfig(), environmentFactory, domainCollectors, preparationCache);
        owner[0] = manager;
        manager.configurePackPartition(null, () -> {
            ScriptPackRegistry.get().refreshLocalPacks();
            return ScriptLocator.discover(type, scriptProperties, preparationCache.filePolicy()).stream()
                    .filter(script -> script.pack == null || script.pack.manifest().descriptor() == null).toList();
        });
        scriptManagers.put(type, manager);
        return manager;
    }

    private ScriptManager createPackManager(ScriptType type, ScriptPack pack) {
        ScriptManager[] owner = new ScriptManager[1];
        ScriptEventBridge scoped = new ScriptEventBridge() {
            public void bindEvents(Value bindings, ScriptType scriptType) {
                eventBridge.bindEvents(bindings, scriptType);
            }
            public void clearListeners(ScriptType scriptType) {
                var context = owner[0] == null ? null : owner[0].activeContextForPackOwner();
                if (context != null) eventBridge.preparePackListeners(scriptType, List.of(), Set.of(context)).finish();
            }
            public void clearListeners(ScriptType scriptType, String scriptId) { eventBridge.clearListeners(scriptType, scriptId); }
            public void clearListenersByPrefix(ScriptType scriptType, String prefix) { eventBridge.clearListenersByPrefix(scriptType, prefix); }
        };
        ScriptManager manager = new ScriptManager(type, scoped, pluginRuntime, scriptProperties,
                new DefaultErrorTracker(NekoJSPaths.get(), core.sandboxConfig()),
                NekoJSPaths.get(), core.sandboxConfig(), environmentFactory, List.of(), preparationCache);
        owner[0] = manager;
        manager.restrictPackModules(pack.root());
        manager.configurePackPartition(ScriptPackRegistry.get().instanceKey(pack),
                () -> ScriptLocator.discover(type, scriptProperties, preparationCache.filePolicy()).stream()
                        .filter(script -> script.pack != null && script.pack.selector().equals(pack.selector())).toList());
        return manager;
    }

    /** Initial platform evaluation follows the same source owner as reload. */
    public void load(ScriptType type) {
        try {
            if (packs.handles(type)) {
                var result = reloadPack(type, null);
                if (!result.success()) throw new IllegalStateException("[NEKO-1017] Package loading failed: " + result.failure());
                if (type == ScriptType.STARTUP) {
                    flushReadyNodeTimers(type);
                    ScriptEvents.post(eventBridge.scriptEventRegistrar());
                    flushReadyNodeTimers(type);
                }
            } else scriptManagerOf(type).loadScripts();
        } finally { if (type == ScriptType.STARTUP) packs.sealStartup(); }
    }

    public PackActivationCoordinator.Result reloadPack(ScriptType type, String selector) {
        try { return packs.reload(type, selector); }
        finally { if (packClosePending) closeSilently(); }
    }

    public PackActivationCoordinator.PreparedReload prepareServerResourceScripts() {
        try {
            return packs.prepareReload(ScriptType.SERVER, null);
        } finally {
            if (packClosePending && !packs.isOwnerOperation()) closeSilently();
        }
    }

    public PackActivationCoordinator.Result commitServerResourceScripts(
            PackActivationCoordinator.PreparedReload pending) {
        try {
            return pending.commit();
        } finally {
            if (packClosePending && !packs.isOwnerOperation()) closeSilently();
        }
    }

    public List<PackActivationCoordinator.View> packActivations(ScriptType type) {
        return packs.views(type);
    }

    /** Author operations share source selection and never rewrite protected cache content. */
    public PackToolResult packTool(String action, String selector,
            ScriptType type, String loader, String minecraft) {
        try {
            if (globalState.isClosed()) throw new IllegalStateException("[NEKO-1018] Package author operation rejected: runtime is closed");
            if (action == null) return new PackToolResult(false, selector, null, "Unknown author operation: null");
            if (selector == null) return new PackToolResult(false, null, null, "source selector is missing or ambiguous");
            var registry = ScriptPackRegistry.get(); registry.refreshLocalPacks();
            var files = preparationCache.filePolicy();
            if (action.equals("create")) {
                Path created = PackTools.create(NekoJSPaths.get().packsRoot(), selector, List.of(type), files);
                registry.refreshLocalPacks();
                return new PackToolResult(true, "GLOBAL:" + selector, created, "created");
            }
            if (action.equals("validate")) {
                var failure = registry.validationFailure(selector);
                if (failure.isPresent()) return new PackToolResult(false, selector, null, failure.get());
            }
            var matches = registry.allPacks().stream().filter(pack -> pack.selector().equalsIgnoreCase(selector)
                    || !selector.contains(":") && pack.id().equals(selector)).toList();
            if (matches.size() != 1) return new PackToolResult(false, selector, null, "source selector is missing or ambiguous");
            var pack = matches.getFirst();
            if (action.equals("validate")) {
                var content = PackTools.validate(pack.root(), files);
                return new PackToolResult(true, pack.selector(), null, content.hash());
            }
            Path exports = NekoJSPaths.get().verifyInsideNekoRootForCreate(NekoJSPaths.get().root().resolve("exports"));
            String name = pack.id() + "-" + pack.version();
            Path output = switch (action) {
                case "archive" -> PackTools.archive(pack.root(), exports.resolve(name + ".nekopack"), files);
                case "jar" -> PackTools.modJar(pack.root(),
                        exports.resolve(name + "-" + loader + "-" + minecraft + ".jar"), loader, minecraft, files);
                default -> throw new IllegalArgumentException("[NEKO-1018] Unknown author operation: " + action);
            };
            return new PackToolResult(true, pack.selector(), output, "written");
        } catch (Exception failure) {
            return new PackToolResult(false, selector, null, failure.getMessage());
        }
    }

    /** Drains ready Node-style timers for {@code type} across the base manager and active packs. */
    public void flushReadyNodeTimers(ScriptType type) {
        try {
            scriptManagerOf(type).flushReadyNodeTimers();
            packs.flushTimers(type);
        } finally { if (packClosePending && !packs.isOwnerOperation()) closeSilently(); }
    }

    /** Revokes world-scoped packs and clears their registered listeners for {@code type}. */
    public void clearWorldPackListeners(ScriptType type, List<ScriptPack> removed) {
        try {
            packs.sourcesRevoked(ScriptPackScope.WORLD);
            globalState.releasePackScope("WORLD");
            ScriptManager manager = scriptManagers.get(type);
            if (manager != null) manager.clearWorldPackListeners(removed);
        } finally { if (packClosePending && !packs.isOwnerOperation()) closeSilently(); }
    }

    /// Reloads the selected script type. `STARTUP` is non-transactional and does not roll back
    /// platform registrations. A clean startup state requires a loader restart.
    ///
    /// For transactional reloads, a failed candidate is discarded and the active generation stays
    /// available. {@link NekoReloadException} provides failure details through
    /// {@link NekoReloadException#report()}.
    public ReloadResult reload(ScriptType type) {
        ScriptManager manager = scriptManagerOf(type);
        List<String> cleanupFailures;
        if (packs.handles(type)) {
            var result = reloadPack(type, null);
            if (!result.success()) throw new NekoReloadException(result.report() != null ? result.report()
                    : new ReloadFailureReport(type, manager.generationId(), ReloadPhase.PREPARATION, null,
                            "PackActivation[" + type.name + "]", "package-operation", new IllegalStateException(result.failure())));
            cleanupFailures = result.cleanupFailures();
        } else {
            cleanupFailures = manager.reloadWithCleanupReport();
        }
        return new ReloadResult(type, true, null, manager.generationId(),
                type == ScriptType.STARTUP ? ReloadPhase.STARTUP : ReloadPhase.COMMIT, null, null, cleanupFailures);
    }

    /// Reloads a single non-pack script file in the active environment for the given type.
    public ReloadResult reloadFile(ScriptType type, Path file) {
        return reloadFile(type, file, ignored -> {});
    }

    /// Notifies the platform when each affected entry loses its old registrations, before re-execution.
    public ReloadResult reloadFile(ScriptType type, Path file, Consumer<String> onEntryRemoved) {
        Objects.requireNonNull(onEntryRemoved, "onEntryRemoved");
        Objects.requireNonNull(file, "file");
        var source = ScriptPackRegistry.get().allPacks().stream()
                .filter(pack -> pack.manifest().descriptor() != null && NekoJSPaths.isInside(file, pack.root()))
                .findFirst();
        if (source.isPresent()) return ReloadResult.failure(type, 0, ReloadPhase.FILE, file.toString(),
                new IllegalStateException("[NEKO-1017] Versioned package files require package reload: " + source.get().selector()));
        ScriptManager manager = scriptManagers.get(type);
        if (manager == null) {
            return ReloadResult.failure(type, 0, ReloadPhase.PREPARATION, file.toString(),
                    new IllegalStateException("No ScriptManager registered for " + type));
        }
        // Only a full candidate reload may recover an isolated, terminated active runtime.
        if (manager.isActiveFailed()) {
            return ReloadResult.failure(type, manager.generationId(), ReloadPhase.PREPARATION, file.toString(),
                    null);
        }
        try {
            var affected = manager.reloadScriptFile(file.toString(), onEntryRemoved);
            if (type == ScriptType.TEST) {
                manager.flushReadyNodeTimers();
            }
            // Termination can isolate the active generation without throwing during evaluation.
            if (manager.isActiveFailed()) {
                var isolation = new IllegalStateException(
                        "script evaluation was terminated and the active generation is isolated", affected.error());
                return new ReloadResult(type, false, isolation, manager.generationId(), ReloadPhase.FILE,
                        file.toString(), affected);
            }
            ReloadPhase phase = type == ScriptType.STARTUP ? ReloadPhase.STARTUP : ReloadPhase.FILE;
            return new ReloadResult(type, affected.outcome() == FileReloadResult.Outcome.SUCCESS,
                    affected.error(), manager.generationId(), phase, file.toString(), affected);
        } catch (Exception e) {
            // Single-file reload uses the active environment rather than a candidate generation.
            return ReloadResult.failure(type, manager.generationId(), ReloadPhase.FILE, file.toString(), e);
        }
    }

    /** Latest finished TEST attempt, including a failed candidate; never reads a guest Context. */
    public TestRunReport latestTestRunReport() {
        return latestTestRunReport;
    }

    /** Executes configured {@link ScriptType#TEST} scripts and captures assertion counts. */
    public synchronized TestRunResult runTests() {
        ScriptManager testManager = scriptManagers.get(ScriptType.TEST);
        if (testManager == null) return TestRunResult.notConfigured();
        boolean packageRun = packs.handles(ScriptType.TEST);
        if (ScriptLocator.discover(ScriptType.TEST, scriptProperties, preparationCache.filePolicy()).isEmpty()) {
            if (packageRun || testManager.hasScripts()) reload(ScriptType.TEST);
            return TestRunResult.notConfigured();
        }
        // The plugin binding is a host object shared across generations. Hold it before
        // execution so failed candidate cleanup cannot invalidate counter observation.
        TestJS assertions = testAssertions();
        int passedBefore = assertions == null ? 0 : assertions.passed();
        int failedBefore = assertions == null ? 0 : assertions.failed();
        boolean executionSucceeded = false;
        try {
            if (packageRun) {
                reload(ScriptType.TEST);
                flushReadyNodeTimers(ScriptType.TEST);
            } else {
                testManager.runTestScripts();
            }
            executionSucceeded = true;
        } finally {
            latestTestRunReport = new TestRunReport(true, executionSucceeded,
                    assertions == null ? 0 : assertions.passed() - passedBefore,
                    assertions == null ? 0 : assertions.failed() - failedBefore);
        }
        return new TestRunResult(true, true, latestTestRunReport);
    }

    private TestJS testAssertions() {
        var binding = pluginRuntime.bindings(ScriptType.TEST).get("Test");
        Object value = binding == null ? null : binding.value();
        return value instanceof TestJS assertions ? assertions : null;
    }

    /** Returns an immutable snapshot of all errors from the core tracker and active packs. */
    public ErrorSnapshot errors() {
        List<ScriptError> errors = new ArrayList<>(core.errorTracker().getAllErrors());
        errors.addAll(packs.errors());
        return new ErrorSnapshot(errors, errors.size());
    }

    /** Returns the core {@link ErrorTracker} shared across base script managers. */
    public ErrorTracker errorTracker() {
        return core.errorTracker();
    }

    @Override
    public void close() {
        closeSilently();
    }

    /// Defers teardown during callbacks or pack operations. After attempting cleanup, rethrows
    /// teardown failures with subsequent failures suppressed.
    public void closeSilently() {
        authoringStopping = true;
        var authoring = authoringRuntime;
        if (authoring != null) authoring.stopControls();
        packs.requestClose();
        if (closed || closeInProgress.get()) return;
        if (ScriptLifecycleGate.isInCallback()) {
            if (!packClosePending) ScriptLifecycleGate.afterCallback(this::closeSilently);
            packClosePending = true;
            return;
        }
        if (packs.isOwnerOperation()) { packClosePending = true; return; }
        if (!closeInProgress.compareAndSet(false, true)) return;
        if (closed) {
            closeInProgress.set(false);
            return;
        }
        packClosePending = false;
        closed = true;
        try {
            Throwable first = null;
            try { mixins.close(); } catch (Throwable failure) { first = failure; }
            try { packs.close(); } catch (Throwable failure) {
                if (first == null) first = failure; else first.addSuppressed(failure);
            }
            List<Map.Entry<ScriptType, ScriptManager>> managersToClose;
            synchronized (scriptManagers) {
                managersToClose = new ArrayList<>(scriptManagers.entrySet());
                scriptManagers.clear();
            }
            for (var entry : managersToClose) {
                try {
                    flushAndCloseManager(entry.getKey(), entry.getValue());
                } catch (Throwable t) {
                    if (first == null) first = t;
                    else first.addSuppressed(t);
                }
            }
            for (ScriptType type : ScriptType.values()) {
                try {
                    eventBridge.clearListeners(type);
                } catch (Throwable t) {
                    if (first == null) first = t;
                    else first.addSuppressed(t);
                }
            }
            try {
                resources.close();
            } catch (Throwable t) {
                if (first == null) first = t;
                else first.addSuppressed(t);
            }
            try {
                preparationCache.close();
            } catch (Throwable t) {
                if (first == null) first = t;
                else first.addSuppressed(t);
            }
            try {
                globalState.closeAll();
            } catch (Throwable t) {
                if (first == null) first = t;
                else first.addSuppressed(t);
            }
            // Closing modification collectors restores the item and block baselines.
            for (CandidateDomainCollector collector : domainCollectors) {
                if (!(collector instanceof AutoCloseable closeable)) continue;
                try {
                    closeable.close();
                } catch (Throwable t) {
                    if (first == null) first = t;
                    else first.addSuppressed(t);
                }
            }
            domainCollectors.clear();
            if (first != null) {
                if (first instanceof Error e) throw e;
                if (first instanceof RuntimeException re) throw re;
                throw new RuntimeException("[NEKO-1017] Runtime root teardown failed after releasing remaining resources", first);
            }
        } finally {
            closeInProgress.set(false);
        }
    }

    private void flushAndCloseManager(ScriptType type, ScriptManager manager) {
        try {
            manager.flushReadyNodeTimers();
        } catch (Throwable ignored) {
            NekoJS.LOGGER.warn("[NEKO-1017] Pending timer flush failed before runtime teardown; type={}", type.name(), ignored);
        }
        manager.close();
    }

    /// A file result preserves the requested path, the first original entry error and all completed
    /// entry views. Other reloads and requests rejected before evaluation have no file result.
    /// A successful replacement can report failures retiring resources of the previous generation.
    public record ReloadResult(ScriptType type, boolean success, Throwable error, long generation,
                               ReloadPhase phase, String sourceLocation, FileReloadResult fileResult,
                               List<String> cleanupFailures) {
        public ReloadResult {
            cleanupFailures = List.copyOf(cleanupFailures);
        }

        public ReloadResult(ScriptType type, boolean success, Throwable error, long generation,
                            ReloadPhase phase, String sourceLocation, FileReloadResult fileResult) {
            this(type, success, error, generation, phase, sourceLocation, fileResult, List.of());
        }

        public ReloadResult(ScriptType type, boolean success, Throwable error, long generation,
                            ReloadPhase phase, String sourceLocation) {
            this(type, success, error, generation, phase, sourceLocation, null);
        }

        public static ReloadResult success(ScriptType type, long generation) {
            return new ReloadResult(type, true, null, generation, ReloadPhase.COMMIT, null);
        }

        public static ReloadResult successFile(ScriptType type, long generation, String sourceLocation) {
            return new ReloadResult(type, true, null, generation, ReloadPhase.FILE, sourceLocation);
        }

        /// Whether the result reports {@link ReloadPhase#STARTUP} or {@link ReloadPhase#FILE}.
        /// In these phases {@link #success()} does not indicate a candidate commit.
        public boolean nonTransactional() {
            return phase == ReloadPhase.STARTUP || phase == ReloadPhase.FILE;
        }

        /// Whether a clean startup state requires a loader restart.
        public boolean requiresLoaderRestart() {
            return phase == ReloadPhase.STARTUP;
        }

        /// Records success without a candidate commit.
        public static ReloadResult successNonTransactional(ScriptType type, long generation, ReloadPhase phase) {
            return new ReloadResult(type, true, null, generation, phase, null);
        }

        /// Records a failure and any available source location, including {@link ReloadPhase#FILE} errors.
        public static ReloadResult failure(ScriptType type, long generation, ReloadPhase phase,
                                           String sourceLocation, Throwable error) {
            return new ReloadResult(type, false, error, generation, phase, sourceLocation);
        }
    }

    /** Outcome of a {@link #runTests()} invocation, including optional assertion statistics. */
    public record TestRunResult(boolean isConfigured, boolean isCompleted,
                                TestRunReport testRunReport) {
        public TestRunResult(boolean isConfigured, boolean isCompleted) {
            this(isConfigured, isCompleted, null);
        }

        public static TestRunResult completed() {
            return new TestRunResult(true, true);
        }

        public static TestRunResult notConfigured() {
            return new TestRunResult(false, false);
        }
    }

    /** Immutable point-in-time snapshot of recorded script errors. */
    public record ErrorSnapshot(Collection<ScriptError> errors, int count) {
        public ErrorSnapshot {
            errors = List.copyOf(errors == null ? List.of() : errors);
            count = errors.size();
        }

        public static ErrorSnapshot of(ErrorTracker tracker) {
            Collection<ScriptError> all = tracker.getAllErrors();
            return new ErrorSnapshot(all, all.size());
        }

        /// Returns an unmodifiable list of the snapshot's frozen diagnostics.
        public List<ScriptDiagnosticRecord> records() {
            return errors.stream().map(ScriptError::diagnostic).toList();
        }
    }
}
