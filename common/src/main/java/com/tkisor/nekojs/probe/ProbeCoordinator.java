package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.authoring.AuthoringPaths;

import com.tkisor.nekojs.api.catalog.NekoScriptCatalog;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.api.plugin.NekoRuntimeAccess;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.probe.events.ProbeEvents;
import com.tkisor.nekojs.probe.events.ProbeOverrides;
import com.tkisor.nekojs.probe.ir.TypeDecl;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import com.tkisor.nekojs.script.WorkspaceGenerator;

/// Coordinates one probe run at a time per instance. Backends in a run may render concurrently.
/// Static probe runs use the default coordinator bound to [NekoJSPaths#get()].
public final class ProbeCoordinator {

    /* ================= Instance State ================= */
    private final NekoJSPaths paths;
    private final ProbeExternalArtifacts externalArtifacts;
    private final ProbeConfigService configService;
    // Overlapping runs could overwrite outputs or clear a backend's rendering cache mid-run.
    private final AtomicBoolean running = new AtomicBoolean();

    /** Constructs with the given game directory path; external side effects use {@link ProbeExternalArtifacts#DEFAULT}. */
    public ProbeCoordinator(NekoJSPaths paths) {
        this(paths, ProbeExternalArtifacts.DEFAULT);
    }

    /** Constructs with the given game directory path and external side effect implementation (use {@link ProbeExternalArtifacts#NONE} in tests to isolate disk writes). */
    public ProbeCoordinator(NekoJSPaths paths, ProbeExternalArtifacts artifacts) {
        this.paths = Objects.requireNonNull(paths, "paths");
        this.externalArtifacts = Objects.requireNonNull(artifacts, "artifacts");
        this.configService = new ProbeConfigService(paths);
    }

    /** Reads probe configuration (delegates to {@link ProbeConfigService}: automatic re-read based on mtime+size timestamp caching). */
    public ProbeConfig readConfig() {
        return configService.readConfig();
    }

    /** Discards the configuration cache, forcing the next {@link #readConfig()} to re-read from disk (used by {@code /nekojs probe reload} for forced refresh). */
    public void reloadConfigCache() {
        configService.reloadConfigCache();
    }

    /** Writes the {@code enabled} status to probe.toml and reloads the cache (used by {@code /nekojs probe enable|disable} commands). */
    public void applyEnabled(boolean enabled) {
        configService.applyEnabled(enabled);
    }

    /** Returns the current probe master switch ({@code == readConfig().enabled()}). */
    public boolean isProbeEnabled() {
        return configService.isProbeEnabled();
    }

    // Default coordinator and static entry points
    private static volatile ProbeCoordinator DEFAULT;
    private static final Object AUTHORING_PATHS_LOCK = new Object();
    private static AuthoringPathsRegistration authoringPathsRegistration;

    /** Binds one runtime root; an old registration cannot unbind a newer root. */
    public static AutoCloseable bindAuthoringPaths(AuthoringPaths paths) {
        AuthoringPathsRegistration registration = new AuthoringPathsRegistration(Objects.requireNonNull(paths, "paths"));
        synchronized (AUTHORING_PATHS_LOCK) {
            authoringPathsRegistration = registration;
        }
        return () -> {
            synchronized (AUTHORING_PATHS_LOCK) {
                if (authoringPathsRegistration == registration) authoringPathsRegistration = null;
            }
        };
    }

    private record AuthoringPathsRegistration(AuthoringPaths paths) {}

    private AuthoringPaths captureAuthoringPaths() throws IOException {
        synchronized (AUTHORING_PATHS_LOCK) {
            if (authoringPathsRegistration != null
                    && authoringPathsRegistration.paths().gameDirectory().equals(paths.gameDir().toRealPath())) {
                return authoringPathsRegistration.paths();
            }
        }
        return AuthoringPaths.resolve(paths.gameDir(), AuthoringPaths.DEFAULT_DIRECTORY);
    }

    /// Keep paths and cached settings together when the active game directory changes.
    private static ProbeCoordinator defaultCoordinator() {
        NekoJSPaths current = NekoJSPaths.get();
        ProbeCoordinator d = DEFAULT;
        if (d == null || d.paths != current) {
            synchronized (ProbeCoordinator.class) {
                current = NekoJSPaths.get();
                d = DEFAULT;
                if (d == null || d.paths != current) {
                    d = new ProbeCoordinator(current);
                    DEFAULT = d;
                }
            }
        }
        return d;
    }

    /** Static facade: Delegates to the global default coordinator to read configuration. */
    public static ProbeConfig config() {
        return defaultCoordinator().readConfig();
    }

    /// Loads `probe.toml` during workspace setup. [ProbeConfigLoader] fills in missing defaults
    /// and falls back to the default configuration on read errors.
    public static void ensureConfigFile() {
        defaultCoordinator().readConfig();
    }

    /** Static facade: Delegates to the global default coordinator to discard configuration cache. */
    public static void reloadConfig() {
        defaultCoordinator().reloadConfigCache();
    }

    /** Static facade: Delegates to the global default coordinator to persist {@code enabled} and reload. */
    public static void setEnabled(boolean enabled) {
        defaultCoordinator().applyEnabled(enabled);
    }

    /// Resets backend-owned editor configuration without overlapping a running generation.
    public static int resetEditorConfigs() {
        return defaultCoordinator().resetEditorConfigsInternal();
    }

    int resetEditorConfigsInternal() {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("[NEKO-4068] Cannot reset editor configurations while Probe is running");
        }
        try {
            int count = resetBackends(ProbeBackendRegistry.get().allBackends(), new ArrayList<>());
            WorkspaceGenerator.createWorkspaceConfigs();
            return count;
        } finally {
            running.set(false);
        }
    }

    private int resetBackends(List<ProbeBackend> targets, List<String> warnings) {
        int reset = 0;
        for (ProbeBackend backend : targets) {
            try {
                backend.resetEditorConfig(paths);
                reset++;
            } catch (Exception e) {
                String warning = "[NEKO-4068] Editor configuration reset failed for "
                        + backend.languageId() + ":" + backend.name();
                warnings.add(warning);
                NekoJS.LOGGER.error(warning, e);
            }
        }
        return reset;
    }

    /** Static facade: Master probe switch for the global default coordinator. */
    public static boolean isEnabled() {
        return defaultCoordinator().isProbeEnabled();
    }

    /**
     * Shared class collection (delegated to {@link ProbeClassCollector#collect}): BFS closure starting from event/binding seeds,
     * filtered by {@link ProbeConfig} packages, returning a deterministic set sorted by fully qualified name.
     */
    public static LinkedHashSet<Class<?>> collectClasses(NekoScriptCatalogSnapshot snapshot, ProbeConfig cfg) {
        return ProbeClassCollector.collect(snapshot, cfg);
    }

    /// Captures the selection, scan settings, validated paths and any requested editor resets.
    public record Request(List<ProbeBackend> backends, ProbeConfig config, Map<String, Path> configuredOutputs,
                          String problem, List<ProbeBackend> resetTargets) {
        public Request {
            backends = List.copyOf(backends);
            Objects.requireNonNull(config, "config");
            configuredOutputs = Map.copyOf(configuredOutputs);
            resetTargets = List.copyOf(resetTargets);
        }

        public Request(List<ProbeBackend> backends, ProbeConfig config, Map<String, Path> configuredOutputs,
                       String problem) {
            this(backends, config, configuredOutputs, problem, List.of());
        }

        public Request withEditorReset() {
            return new Request(backends, config, configuredOutputs, problem, ProbeBackendRegistry.get().allBackends());
        }
    }

    public static Request select(ProbeBackendSelector selector, String language, String name) {
        var coordinator = defaultCoordinator();
        return coordinator.selectRequest(selector, language, name, coordinator.readConfig());
    }

    Request selectRequest(ProbeBackendSelector selector, String language, String name, ProbeConfig cfg) {
        var backends = selector.select(language, name, cfg);
        if (selector.selectsEngineReference(language, name)) {
            try {
                return new Request(backends, cfg, selector.configuredOutputs(paths, cfg), null);
            } catch (RuntimeException failure) {
                return new Request(backends, cfg, Map.of(), "[NEKO-1032] Probe generation was rejected: " + failure.getMessage());
            }
        }
        return new Request(backends, cfg, Map.of(), null);
    }

    public static Request selectAll(ProbeBackendSelector selector) {
        return new Request(selector.selectAll(), config(), Map.of(), null);
    }

    /// Collects classes once and invokes [ProbeExternalArtifacts] before backend rendering.
    /// Backend results include event and editor configuration warnings.
    ///
    /// An overlapping call on this coordinator fails with `probe already running`. Only the first
    /// backend targeting each output directory runs; later conflicts return failures.
    ///
    /// @param snapshot current catalog snapshot
    /// @param backends backends in selection order, with priority and name already resolved
    /// @return results in input order, or a single failure if no backend was selected
    public List<ProbeBackend.GenerateResult> runProbe(NekoScriptCatalogSnapshot snapshot, List<ProbeBackend> backends) {
        return runProbe(snapshot, new Request(backends, readConfig(), Map.of(), null));
    }

    List<ProbeBackend.GenerateResult> runProbe(NekoScriptCatalogSnapshot snapshot, Request request) {
        return runProbe(snapshot, request, Supplier::get);
    }

    private List<ProbeBackend.GenerateResult> runProbe(NekoScriptCatalogSnapshot snapshot, Request request,
            Function<Supplier<ProbeOverrides>, ProbeOverrides> dispatch) {
        if (request.problem() != null) return List.of(ProbeBackend.GenerateResult.failure(request.problem()));
        var backends = request.backends();
        if (backends.isEmpty()) {
            return List.of(ProbeBackend.GenerateResult.failure("no probe backend selected"));
        }
        if (!running.compareAndSet(false, true)) {
            return backends.stream()
                    .map(b -> ProbeBackend.GenerateResult.failure("probe already running"))
                    .toList();
        }
        try {
            return runProbeLocked(snapshot, request, dispatch);
        } finally {
            running.set(false);
        }
    }

    private List<ProbeBackend.GenerateResult> runProbeLocked(NekoScriptCatalogSnapshot snapshot, Request request,
            Function<Supplier<ProbeOverrides>, ProbeOverrides> dispatch) {
        ProbeConfig cfg = request.config();
        var backends = request.backends();
        if (!cfg.enabled()) {
            return backends.stream()
                    .map(b -> ProbeBackend.GenerateResult.failure("probe disabled in probe.toml"))
                    .toList();
        }
        // Skip collection and output writes when scanning is disabled.
        if (cfg.scan().mode() == ProbeConfig.ScanConfig.ScanMode.NONE) {
            return backends.stream()
                    .map(b -> ProbeBackend.GenerateResult.failure("probe disabled (scan mode=NONE in probe.toml)"))
                    .toList();
        }

        final AuthoringPaths authoringPaths;
        try {
            authoringPaths = captureAuthoringPaths();
        } catch (IOException failure) {
            NekoJS.LOGGER.error("[NEKO-1019] Probe authoring destinations could not be resolved; generation was skipped", failure);
            return backends.stream().map(backend -> ProbeBackend.GenerateResult.failureOf(failure)).toList();
        }

        List<String> runWarnings = new ArrayList<>();
        LinkedHashSet<Class<?>> collected = ProbeClassCollector.collect(snapshot, cfg, runWarnings);
        NekoJSPaths paths = this.paths;

        // Build the shared IR only if a backend or type listener needs it.
        boolean needIr = ProbeEvents.MODIFY_TYPE.hasListeners()
                || ProbeEvents.ASSIGN_TYPE.hasListeners()
                || backends.stream().anyMatch(ProbeBackend::requiresIr);
        // Reflection, backend generation and nested rendering tasks share this pool.
        int poolSize = Math.max(2, Runtime.getRuntime().availableProcessors());
        ExecutorService sharedPool = Executors.newFixedThreadPool(poolSize);
        try {
            Map<String, TypeDecl> declarations = needIr
                    ? ProbeIrBuilder.reflectTypes(collected, sharedPool, runWarnings) : Map.of();
            ProbeOverrides overrides = dispatch.apply(() -> {
                // Reset only after admission and owner validation. A rejected or stopped
                // generation must not delete files belonging to the current workspace.
                resetBackends(request.resetTargets(), runWarnings);
                return ProbeIrBuilder.collectOverrides(declarations, runWarnings);
            });
            List<TypeDecl> sharedIr = needIr ? List.copyOf(declarations.values()) : null;

            // Backend contributions merge into the base configuration created here.
            try {
                Path baseDir = paths.gameDir().resolve(cfg.baseDir());
                externalArtifacts.generate(baseDir, authoringPaths);
            } catch (Exception e) {
                NekoJS.LOGGER.error("Probe external artifacts failed", e);
            }

            List<Class<?>> collectedList = List.copyOf(collected);
            EditorConfigContributor editorConfigs = new FileEditorConfigContributor();
            ProbeBackend.GenerateResult[] orderedResults = new ProbeBackend.GenerateResult[backends.size()];
            record BackendTask(int index, ProbeBackend backend, ProbeContext ctx) {}
            List<BackendTask> runnableTasks = new ArrayList<>(backends.size());
            // Cleanup in a shared directory could erase another backend's output.
            Set<Path> seenOutputDirs = new HashSet<>();
            for (int i = 0; i < backends.size(); i++) {
                ProbeBackend backend = backends.get(i);
                Path langDir = request.configuredOutputs().get(backend.languageId());
                if (langDir == null) langDir = backend.outputDir(paths, cfg).normalize();
                if (!seenOutputDirs.add(langDir)) {
                    NekoJS.LOGGER.warn("Probe backend {}:{} skipped: output directory {} is also targeted by another selected backend in this run",
                            backend.languageId(), backend.name(), langDir);
                    orderedResults[i] = ProbeBackend.GenerateResult.failure(
                            "skipped: duplicate output directory " + langDir + " (already generated by another selected backend)");
                    continue;
                }
                ProbeContext ctx = new ProbeContext.Of(
                        snapshot,
                        collectedList,
                        cfg,
                        paths,
                        backend.languageId(),
                        langDir,
                        sharedIr,
                        overrides,
                        sharedPool,
                        authoringPaths);
                runnableTasks.add(new BackendTask(i, backend, ctx));
            }

            if (runnableTasks.size() == 1) {
                BackendTask task = runnableTasks.get(0);
                orderedResults[task.index()] = runSingleBackend(task.backend(), task.ctx(), editorConfigs, runWarnings);
            } else if (runnableTasks.size() > 1) {
                // Leave a worker for nested rendering tasks to avoid pool starvation when backends wait.
                int maxPoolSubmissions = Math.min(runnableTasks.size(), poolSize - 1);
                List<Integer> futureIndices = new ArrayList<>(maxPoolSubmissions);
                List<Future<ProbeBackend.GenerateResult>> futures = new ArrayList<>(maxPoolSubmissions);
                for (int i = 0; i < maxPoolSubmissions; i++) {
                    BackendTask task = runnableTasks.get(i);
                    futureIndices.add(task.index());
                    futures.add(sharedPool.submit(() -> runSingleBackend(task.backend(), task.ctx(), editorConfigs, runWarnings)));
                }
                for (int i = maxPoolSubmissions; i < runnableTasks.size(); i++) {
                    BackendTask task = runnableTasks.get(i);
                    orderedResults[task.index()] = runSingleBackend(task.backend(), task.ctx(), editorConfigs, runWarnings);
                }
                for (int i = 0; i < futures.size(); i++) {
                    int resultIndex = futureIndices.get(i);
                    try {
                        orderedResults[resultIndex] = futures.get(i).get();
                    } catch (InterruptedException e) {
                        for (Future<ProbeBackend.GenerateResult> future : futures) {
                            future.cancel(true);
                        }
                        for (int j = i; j < futures.size(); j++) {
                            orderedResults[futureIndices.get(j)] = ProbeBackend.GenerateResult.failureOf(e);
                        }
                        sharedPool.shutdownNow();
                        // Clear interrupt flag temporarily so awaitTermination waits for cancelled tasks before releasing running.
                        Thread.interrupted();
                        try {
                            if (!sharedPool.awaitTermination(5, TimeUnit.SECONDS)) {
                                NekoJS.LOGGER.warn("Probe sharedPool did not terminate within timeout after interruption");
                            }
                        } catch (InterruptedException ignored) {
                            // Interrupt status is restored below.
                        } finally {
                            Thread.currentThread().interrupt();
                        }
                        break;
                    } catch (ExecutionException e) {
                        Throwable cause = e.getCause() != null ? e.getCause() : e;
                        orderedResults[resultIndex] = ProbeBackend.GenerateResult.failureOf(cause);
                    }
                }
            }

            return List.of(orderedResults);
        } finally {
            sharedPool.shutdown();
        }
    }

    private static ProbeBackend.GenerateResult runSingleBackend(
            ProbeBackend backend,
            ProbeContext ctx,
            EditorConfigContributor editorConfigs,
            List<String> runWarnings) {
        ProbeBackend.GenerateResult result;
        try {
            result = backend.generate(ctx);
        } catch (Exception e) {
            NekoJS.LOGGER.error("Probe backend {}:{} failed", backend.languageId(), backend.name(), e);
            result = ProbeBackend.GenerateResult.failureOf(e);
        }
        // Outputs are already committed. Serialize editor updates and report merge failures as warnings.
        List<String> backendWarnings = new ArrayList<>();
        if (result.success()) {
            try {
                synchronized (editorConfigs) {
                    backend.contributeEditorConfig(editorConfigs, ctx);
                }
            } catch (Exception e) {
                NekoJS.LOGGER.debug("Probe backend {}:{} editor-config contribution failed",
                        backend.languageId(), backend.name(), e);
                backendWarnings.add("editor-config contribution failed for " + backend.languageId() + ":"
                        + backend.name() + " (" + e + ")");
            }
        }
        if (!runWarnings.isEmpty()) {
            backendWarnings.addAll(0, runWarnings);
        }
        return ProbeBackend.GenerateResult.withWarnings(result, backendWarnings);
    }

    /// Runs the selected backends through the default coordinator.
    public static List<ProbeBackend.GenerateResult> run(NekoScriptCatalogSnapshot snapshot, List<ProbeBackend> backends) {
        return defaultCoordinator().runProbe(snapshot, backends);
    }

    public static List<ProbeBackend.GenerateResult> run(NekoScriptCatalogSnapshot snapshot, Request request) {
        return defaultCoordinator().runProbe(snapshot, request);
    }

    /// Starts generation from the script owner thread. Only live Probe events return to that
    /// thread. Reflection, rendering and file writes stay on workers.
    public static CompletableFuture<List<ProbeBackend.GenerateResult>> runAsync(
            NekoScriptCatalogSnapshot snapshot, Request request, Executor owner, BooleanSupplier active) {
        return defaultCoordinator().runProbeAsync(snapshot, request, owner, active);
    }

    CompletableFuture<List<ProbeBackend.GenerateResult>> runProbeAsync(
            NekoScriptCatalogSnapshot snapshot, Request request, Executor owner, BooleanSupplier active) {
        Thread caller = Thread.currentThread();
        // The common pool may see the raw game jars instead of the loader's transformed
        // classes. Give this run and its reflection pool the caller's loader without
        // copying server thread locals or changing any shared worker.
        ClassLoader gameLoader = caller.getContextClassLoader();
        return CompletableFuture.supplyAsync(() -> runProbe(snapshot, request,
                events -> dispatchEvents(caller, owner, active, events)), task -> {
            Thread worker = Thread.ofPlatform().name("NekoJS Probe").daemon()
                    .inheritInheritableThreadLocals(false).unstarted(task);
            worker.setContextClassLoader(gameLoader);
            worker.start();
        });
    }

    private static ProbeOverrides dispatchEvents(Thread caller, Executor owner, BooleanSupplier active,
                                                Supplier<ProbeOverrides> events) {
        // A stopped server can drop queued work or execute it inline on the submitting worker.
        // Only cancel unclaimed work. Once started, callbacks own the IR until they return.
        AtomicBoolean claimed = new AtomicBoolean();
        var result = CompletableFuture.supplyAsync(() -> {
            if (!claimed.compareAndSet(false, true) || Thread.currentThread() != caller || !active.getAsBoolean()) {
                throw new IllegalStateException("[NEKO-4069] Probe events require the active script owner thread");
            }
            return events.get();
        }, owner);
        while (!claimed.get()) {
            try {
                return result.get(100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException pending) {
                if (!active.getAsBoolean() && claimed.compareAndSet(false, true)) {
                    result.cancel(false);
                    throw new IllegalStateException("[NEKO-4069] Server stopped before Probe events could run");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                if (claimed.compareAndSet(false, true)) result.cancel(false);
                else result.join();
                throw new IllegalStateException("[NEKO-4069] Interrupted while waiting for Probe events", interrupted);
            } catch (ExecutionException failed) {
                break;
            }
        }
        return result.join();
    }

    /// Runs the configured startup probe and logs the results. Requires `enabled`, `runAtStartup`
    /// and a scan mode other than `NONE`.
    ///
    /// @return whether the probe call completed, even if individual backends reported failures
    public static boolean runStartupProbeIfConfigured() {
        return runStartupProbeIfConfigured(null);
    }

    /** Runs the startup probe pass if configured in the loaded {@link ProbeConfig}, returning whether it executed. */
    public static boolean runStartupProbeIfConfigured(ProbeBackendSelector selector) {
        ProbeConfig cfg = config();
        if (!cfg.enabled() || !cfg.runAtStartup()) return false;
        if (cfg.scan().mode() == ProbeConfig.ScanConfig.ScanMode.NONE) return false;
        try {
            var coordinator = defaultCoordinator();
            var request = coordinator.selectRequest(selector == null ? ProbeBackendSelector.legacy() : selector, null, null, cfg);
            if (request.problem() != null) {
                NekoJS.LOGGER.warn("{}", request.problem());
                return false;
            }
            if (request.backends().isEmpty()) {
                NekoJS.LOGGER.warn("Startup probe skipped: no typescript backend registered");
                return false;
            }
            var snapshot = NekoScriptCatalog.snapshot(NekoRuntimeAccess.get());
            for (ProbeBackend.GenerateResult r : coordinator.runProbe(snapshot, request)) {
                if (r.success()) {
                    NekoJS.LOGGER.info("Startup probe: {} files in {}ms{}",
                            r.filesGenerated(), r.durationMs(), r.outputDir() == null ? "" : " -> " + r.outputDir());
                } else {
                    NekoJS.LOGGER.warn("Startup probe failed: {}", r.message());
                }
                for (String w : r.warnings()) {
                    NekoJS.LOGGER.warn("Startup probe warning: {}", w);
                }
            }
        } catch (Exception t) {
            NekoJS.LOGGER.error("Startup probe crashed (server start continues)", t);
            return false;
        }
        return true;
    }

    /** Number of registered backends; for diagnostics. */
    public static int registeredBackendCount() {
        return ProbeBackendRegistry.get().registrars().size();
    }

    /** Collects classes only and renders nothing; for diagnostics and tests. */
    public static Set<Class<?>> collectOnly(NekoScriptCatalogSnapshot snapshot) {
        return collectClasses(snapshot, config());
    }
}
