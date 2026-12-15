package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.authoring.AuthoringPaths;

import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.probe.events.ProbeOverrides;
import com.tkisor.nekojs.probe.ir.TypeDecl;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.Objects;

/// Supplies each backend with its language and output directory, along with the shared
/// catalog, collected classes, optional declaration IR and worker pool.
public interface ProbeContext {

    /**
     * Catalog snapshot: events, bindings, adapters, recipe namespaces, registry types, managed
     * APIs and more.
     */
    NekoScriptCatalogSnapshot snapshot();

    /**
     * Classes found by the shared reflection closure, already filtered by the {@link ProbeConfig}
     * package rules. The list still holds {@code Class<?>} entries.
     */
    List<Class<?>> collectedClasses();

    /** Loaded probe configuration. */
    ProbeConfig config();

    /** The shared paths instance. */
    NekoJSPaths paths();

    /** Captured AI destinations, independent of the declaration output directory. */
    default AuthoringPaths authoringPaths() {
        return standaloneAuthoringPaths(paths());
    }

    /** Resolves defaults for standalone callers without consulting runtime configuration. */
    static AuthoringPaths standaloneAuthoringPaths(NekoJSPaths paths) {
        try {
            return AuthoringPaths.resolve(paths.gameDir(), AuthoringPaths.DEFAULT_DIRECTORY);
        } catch (IOException failure) {
            throw new UncheckedIOException("[NEKO-1019] Probe authoring destinations could not be resolved.", failure);
        }
    }

    /** Language id that the current backend targets. */
    String languageId();

    /** Output directory of the current backend, i.e. {@link ProbeBackend#outputDir}. */
    Path languageDir();

    /// Shared, unmodifiable declaration list after script edits and type redirections.
    /// Returns `null` when no backend or type event listener requires the IR.
    List<TypeDecl> ir();

    /**
     * Result collected from {@code probe.add_global} and {@code probe.snippets}. Never null; it is
     * empty when neither event has listeners.
     */
    ProbeOverrides overrides();

    /// Returns the coordinator-owned pool, or `null` when none is provided.
    /// Backends may run concurrently and must not close the shared pool.
    default ExecutorService sharedPool() {
        return null;
    }

    /** Simple immutable implementation. */
    record Of(
            NekoScriptCatalogSnapshot snapshot,
            List<Class<?>> collectedClasses,
            ProbeConfig config,
            NekoJSPaths paths,
            String languageId,
            Path languageDir,
            List<TypeDecl> ir,
            ProbeOverrides overrides,
            ExecutorService sharedPool,
            AuthoringPaths authoringPaths
    ) implements ProbeContext {
        public Of {
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(config, "config");
            Objects.requireNonNull(paths, "paths");
            Objects.requireNonNull(languageId, "languageId");
            Objects.requireNonNull(languageDir, "languageDir");
            collectedClasses = List.copyOf(collectedClasses == null ? List.of() : collectedClasses);
            ir = ir == null ? null : List.copyOf(ir);
            overrides = overrides == null ? ProbeOverrides.empty() : overrides;
        }

        /** Standalone render-only callers need not create a game directory until publication. */
        @Override public AuthoringPaths authoringPaths() {
            return authoringPaths == null ? standaloneAuthoringPaths(paths) : authoringPaths;
        }

        /** Compatibility constructor for callers without root-owned authoring destinations. */
        public Of(NekoScriptCatalogSnapshot snapshot,
                  List<Class<?>> collectedClasses,
                  ProbeConfig config,
                  NekoJSPaths paths,
                  String languageId,
                  Path languageDir,
                  List<TypeDecl> ir,
                  ProbeOverrides overrides,
                  ExecutorService sharedPool) {
            this(snapshot, collectedClasses, config, paths, languageId, languageDir, ir, overrides, sharedPool,
                    null);
        }

        /// Uses a standalone context without a shared worker pool.
        public Of(NekoScriptCatalogSnapshot snapshot,
                  List<Class<?>> collectedClasses,
                  ProbeConfig config,
                  NekoJSPaths paths,
                  String languageId,
                  Path languageDir,
                  List<TypeDecl> ir,
                  ProbeOverrides overrides) {
            this(snapshot, collectedClasses, config, paths, languageId, languageDir, ir, overrides, null);
        }

        /// Uses empty overrides and no shared worker pool.
        public Of(NekoScriptCatalogSnapshot snapshot,
                  List<Class<?>> collectedClasses,
                  ProbeConfig config,
                  NekoJSPaths paths,
                  String languageId,
                  Path languageDir,
                  List<TypeDecl> ir) {
            this(snapshot, collectedClasses, config, paths, languageId, languageDir, ir, ProbeOverrides.empty(), null);
        }

        /// Uses no declaration IR, overrides or shared worker pool.
        public Of(NekoScriptCatalogSnapshot snapshot,
                  List<Class<?>> collectedClasses,
                  ProbeConfig config,
                  NekoJSPaths paths,
                  String languageId,
                  Path languageDir) {
            this(snapshot, collectedClasses, config, paths, languageId, languageDir, null, ProbeOverrides.empty(), null);
        }
    }
}
