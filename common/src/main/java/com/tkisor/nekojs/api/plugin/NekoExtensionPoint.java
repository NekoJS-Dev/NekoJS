package com.tkisor.nekojs.api.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/// Self-contained definition of a plugin extension point.
///
/// An extension point collects contributions from registered plugins during bootstrap and
/// produces an immutable product. Providers register points via [NekoExtensionRegistry#register]
/// inside [NekoExtensionProvider#registerPluginExtensionPoints]; registration returns a
/// [NekoExtensionHandle] that exposes the finished product once bootstrap completes.
///
/// Execution order is determined by dependency topology:
/// - Required dependencies ([#dependencies()]) must be registered in the same bootstrap; a missing
///   target fails bootstrap before any collection runs, and cycles fail fast.
/// - Optional dependencies ([#optionalDependencies()]) are skipped when absent from the bootstrap,
///   but participate in topological ordering and cycle detection whenever present.
///
/// A point can read finished products of earlier points through [NekoExtensionContext]. If the
/// accumulator returned by the initializer implements [Sealable], [Sealable#seal()] is invoked
/// immediately after the finisher returns.
///
/// @param <R> type of the finished product produced by this extension point
public final class NekoExtensionPoint<R> {

    private static final Predicate<NekoExtensionContext> ALWAYS = context -> true;

    private final Spec<?, ?, R> spec;

    private NekoExtensionPoint(Spec<?, ?, R> spec) {
        this.spec = spec;
    }

    /// Starts building an extension point that collects from every [NekoJSPlugin].
    ///
    /// @param id globally unique point id (e.g. `mymod:machines`); must not be null or blank
    /// @throws IllegalArgumentException if `id` is null or blank
    public static Builder<NekoJSPlugin> builder(String id) {
        return builder(id, NekoJSPlugin.class);
    }

    /// Starts building an extension point that collects only from plugins matching `pluginType`.
    ///
    /// @param id         globally unique point id; must not be null or blank
    /// @param pluginType plugin subtype filter passed to the collector; must not be null
    /// @throws IllegalArgumentException if `id` is null or blank
    /// @throws NullPointerException     if `pluginType` is null
    public static <P extends NekoJSPlugin> Builder<P> builder(String id, Class<P> pluginType) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Extension point id must not be blank");
        }
        Objects.requireNonNull(pluginType, "pluginType");
        return new Builder<>(id, pluginType, ALWAYS, Set.of(), Set.of());
    }

    /// Unique extension point id within one bootstrap.
    public String id() {
        return spec.id();
    }

    /// Immutable set of required dependency point ids. Missing targets fail bootstrap before
    /// collection starts.
    public Set<String> dependencies() {
        return spec.dependencies();
    }

    /// Immutable set of optional dependency point ids. Missing targets are ignored; present
    /// targets participate in topological ordering and cycle detection.
    public Set<String> optionalDependencies() {
        return spec.optionalDependencies();
    }

    /// Evaluates whether this point should run in the given bootstrap environment.
    public boolean isEnabled(NekoExtensionContext context) {
        Objects.requireNonNull(context, "context");
        return spec.enabled().test(context);
    }

    /// Runs the full collection lifecycle for this point: initializes the accumulator, collects
    /// each matching plugin in list order, runs the finisher, and seals the accumulator if it
    /// implements [Sealable].
    public R collect(List<? extends NekoJSPlugin> plugins, NekoExtensionContext context) {
        Objects.requireNonNull(plugins, "plugins");
        Objects.requireNonNull(context, "context");
        return collectSpec(spec, plugins, context);
    }

    private static <P extends NekoJSPlugin, A, R> R collectSpec(
            Spec<P, A, R> spec,
            List<? extends NekoJSPlugin> plugins,
            NekoExtensionContext context) {
        A acc = spec.initializer().apply(context);
        Class<P> pluginType = spec.pluginType();
        for (NekoJSPlugin plugin : plugins) {
            if (pluginType.isInstance(plugin)) {
                spec.collector().accept(pluginType.cast(plugin), acc);
            }
        }
        R product = spec.finisher().apply(acc);
        if (acc instanceof Sealable sealable) {
            sealable.seal();
        }
        return product;
    }

    Spec<?, ?, R> spec() {
        return spec;
    }

    @Override
    public String toString() {
        return "NekoExtensionPoint[" + spec.id() + "]";
    }

    record Spec<P extends NekoJSPlugin, A, R>(
            String id,
            Class<P> pluginType,
            Predicate<NekoExtensionContext> enabled,
            Function<NekoExtensionContext, A> initializer,
            BiConsumer<P, A> collector,
            Function<A, R> finisher,
            Set<String> dependencies,
            Set<String> optionalDependencies) {
    }

    private interface SpecFactory<A> {
        <R> Spec<?, A, R> create(Function<A, R> finisher);
    }

    /// Stage 1: configures environment predicates and dependency edges before supplying the
    /// accumulator initializer. Every configuration call returns a new immutable builder instance.
    public static final class Builder<P extends NekoJSPlugin> {
        private final String id;
        private final Class<P> pluginType;
        private final Predicate<NekoExtensionContext> enabled;
        private final Set<String> dependencies;
        private final Set<String> optionalDependencies;

        private Builder(
                String id,
                Class<P> pluginType,
                Predicate<NekoExtensionContext> enabled,
                Set<String> dependencies,
                Set<String> optionalDependencies) {
            this.id = id;
            this.pluginType = pluginType;
            this.enabled = enabled;
            this.dependencies = dependencies;
            this.optionalDependencies = optionalDependencies;
        }

        /// Replaces the environment predicate that decides whether this point runs.
        public Builder<P> enabledWhen(Predicate<NekoExtensionContext> predicate) {
            Objects.requireNonNull(predicate, "predicate");
            return new Builder<>(id, pluginType, predicate, dependencies, optionalDependencies);
        }

        /// Restricts collection to client processes; equivalent to `enabledWhen(NekoExtensionContext::client)`.
        public Builder<P> clientOnly() {
            return enabledWhen(NekoExtensionContext::client);
        }

        /// Adds required ordering dependencies by point instance. Missing targets fail bootstrap.
        public Builder<P> dependsOn(NekoExtensionPoint<?>... points) {
            Set<String> next = appendPointIds(dependencies, points, "points");
            return new Builder<>(id, pluginType, enabled, next, optionalDependencies);
        }

        /// Adds required ordering dependencies by point id. Missing targets fail bootstrap.
        public Builder<P> dependsOn(String... pointIds) {
            Set<String> next = appendIds(dependencies, pointIds, "pointIds");
            return new Builder<>(id, pluginType, enabled, next, optionalDependencies);
        }

        /// Adds optional ordering dependencies by point instance. Absent targets are skipped;
        /// present targets participate in topological ordering and cycle detection.
        public Builder<P> dependsOnOptional(NekoExtensionPoint<?>... points) {
            Set<String> next = appendPointIds(optionalDependencies, points, "points");
            return new Builder<>(id, pluginType, enabled, dependencies, next);
        }

        /// Adds optional ordering dependencies by point id. Absent targets are skipped; present
        /// targets participate in topological ordering and cycle detection.
        public Builder<P> dependsOnOptional(String... pointIds) {
            Set<String> next = appendIds(optionalDependencies, pointIds, "pointIds");
            return new Builder<>(id, pluginType, enabled, dependencies, next);
        }

        /// Advances to stage 2 with the accumulator factory. The initializer receives the
        /// [NekoExtensionContext] for reading products of earlier points.
        public <A> CollectorStage<P, A> initializer(Function<NekoExtensionContext, A> initializer) {
            Objects.requireNonNull(initializer, "initializer");
            return new CollectorStage<>(id, pluginType, enabled, dependencies, optionalDependencies, initializer);
        }

        private static Set<String> appendPointIds(
                Set<String> existing, NekoExtensionPoint<?>[] points, String paramName) {
            Objects.requireNonNull(points, paramName);
            if (points.length == 0) {
                return existing;
            }
            Set<String> merged = new LinkedHashSet<>(existing);
            for (NekoExtensionPoint<?> point : points) {
                Objects.requireNonNull(point, "point");
                merged.add(point.id());
            }
            return Collections.unmodifiableSet(merged);
        }

        private static Set<String> appendIds(
                Set<String> existing, String[] pointIds, String paramName) {
            Objects.requireNonNull(pointIds, paramName);
            if (pointIds.length == 0) {
                return existing;
            }
            Set<String> merged = new LinkedHashSet<>(existing);
            for (String pointId : pointIds) {
                if (pointId == null || pointId.isBlank()) {
                    throw new IllegalArgumentException("Dependency point id must not be blank");
                }
                merged.add(pointId);
            }
            return Collections.unmodifiableSet(merged);
        }
    }

    /// Stage 2: supplies the plugin collector callback. Immutable and reusable across branches.
    public static final class CollectorStage<P extends NekoJSPlugin, A> {
        private final String id;
        private final Class<P> pluginType;
        private final Predicate<NekoExtensionContext> enabled;
        private final Set<String> dependencies;
        private final Set<String> optionalDependencies;
        private final Function<NekoExtensionContext, A> initializer;

        private CollectorStage(
                String id,
                Class<P> pluginType,
                Predicate<NekoExtensionContext> enabled,
                Set<String> dependencies,
                Set<String> optionalDependencies,
                Function<NekoExtensionContext, A> initializer) {
            this.id = id;
            this.pluginType = pluginType;
            this.enabled = enabled;
            this.dependencies = dependencies;
            this.optionalDependencies = optionalDependencies;
            this.initializer = initializer;
        }

        /// Advances to stage 3 with the callback that folds each matching plugin into the accumulator.
        public FinisherStage<A> collector(BiConsumer<P, A> collector) {
            Objects.requireNonNull(collector, "collector");
            SpecFactory<A> factory = new SpecFactory<>() {
                @Override
                public <R> Spec<?, A, R> create(Function<A, R> finisher) {
                    return new Spec<>(
                            id, pluginType, enabled, initializer, collector, finisher,
                            dependencies, optionalDependencies);
                }
            };
            return new FinisherStage<>(factory);
        }
    }

    /// Stage 3: supplies the finisher function that converts the accumulator into the final product.
    /// Immutable and reusable across branches.
    public static final class FinisherStage<A> {
        private final SpecFactory<A> specFactory;

        private FinisherStage(SpecFactory<A> specFactory) {
            this.specFactory = specFactory;
        }

        /// Advances to stage 4 with the finisher that freezes or transforms the accumulator.
        public <R> FinalStage<R> finisher(Function<A, R> finisher) {
            Objects.requireNonNull(finisher, "finisher");
            return new FinalStage<>(specFactory.create(finisher));
        }
    }

    /// Stage 4: terminal stage that constructs the immutable [NekoExtensionPoint].
    public static final class FinalStage<R> {
        private final Spec<?, ?, R> spec;

        private FinalStage(Spec<?, ?, R> spec) {
            this.spec = spec;
        }

        /// Builds the extension point.
        public NekoExtensionPoint<R> build() {
            return new NekoExtensionPoint<>(spec);
        }
    }
}
