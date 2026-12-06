package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.ScriptTypePredicate;
import com.tkisor.nekojs.api.contract.VerifiedApiContract;
import com.tkisor.nekojs.api.contract.VerifiedContractSet;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.plugin.NekoExtensionContext;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.api.plugin.OwnedPlugin;
import com.tkisor.nekojs.api.surface.ApiContributionRegistry;
import com.tkisor.nekojs.api.surface.ApiRuntimeProvider;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.LegacyGlobalReservation;
import com.tkisor.nekojs.core.api.FrozenApiRegistrySet;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.script.ScriptTypedValue;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/// Plugin bootstrap engine: extension point registration -> topological collection -> produces [NekoPluginRuntime].
///
/// **Point-first execution order:** sequentially executes each enabled extension point in topological
/// order: `initializer builds accumulator -> iterates plugin collectors -> finisher produces result ->
/// seal -> publish -> next point`. Later points can read earlier points' products via
/// [NekoExtensionContext#result]. Products are published to the bootstrap context, the returned
/// [NekoExtensionHandle], and the result container handed to [NekoPluginRuntime].
public final class NekoPluginBootstrap {

    private NekoPluginBootstrap() {
    }

    public static NekoPluginRuntime bootstrap(List<NekoJSPlugin> plugins, ScriptPropertyRegistry scriptProperties) {
        return new NekoPluginRuntime(collect(plugins, plugin -> plugin.getClass().getName(), scriptProperties),
                null, Map.of());
    }

    public static NekoPluginRuntime bootstrapOwned(
            List<OwnedPlugin> ownedPlugins,
            ScriptPropertyRegistry scriptProperties,
            VerifiedContractSet contracts) {
        return bootstrapOwned(ownedPlugins, scriptProperties, contracts, List.of(), Map.of());
    }

    static NekoPluginRuntime bootstrapOwned(
            List<OwnedPlugin> ownedPlugins,
            ScriptPropertyRegistry scriptProperties,
            VerifiedContractSet contracts,
            List<ApiContributionRegistry> builtInContributions,
            Map<ApiSymbolId, Object> managedApiImplementations) {
        Objects.requireNonNull(ownedPlugins, "ownedPlugins");
        Objects.requireNonNull(contracts, "contracts");
        Objects.requireNonNull(builtInContributions, "builtInContributions");
        Objects.requireNonNull(managedApiImplementations, "managedApiImplementations");

        List<NekoJSPlugin> plugins = ownedPlugins.stream()
                .map(OwnedPlugin::plugin)
                .toList();
        // Addon attribution for extension-registry failures: provider
        // registration, duplicate ids, freeze-window violations and dependency errors
        // name the plugin that caused them. Owned bootstrap uses the owner identity,
        // the plain overload falls back to the plugin class name.
        Map<NekoJSPlugin, String> ownerLabels = new IdentityHashMap<>();
        for (OwnedPlugin owned : ownedPlugins) {
            ownerLabels.putIfAbsent(owned.plugin(), owned.identity().ownerId());
        }

        Map<String, Object> products = collect(plugins, ownerLabels::get, scriptProperties);

        List<ApiContributionRegistry> managedContributions = new ArrayList<>(builtInContributions);
        for (OwnedPlugin owned : ownedPlugins) {
            List<VerifiedApiContract> ownerContracts = contracts.forOwner(owned.identity().ownerId());
            if (ownerContracts.isEmpty()) {
                continue;
            }
            VerifiedContractSet ownerContractSet = VerifiedContractSet.of(
                    ownerContracts.toArray(VerifiedApiContract[]::new));
            ApiContributionRegistry registry = ApiContributionRegistry.ownedBy(
                    owned.identity(), ownerContractSet);
            owned.plugin().registerApiSurface(registry);
            managedContributions.add(registry);
        }

        List<LegacyGlobalReservation> legacyReservations = buildLegacyReservations(products);

        List<EnvironmentKey> environmentKeys = buildEnvironmentKeys();

        ApiRuntimeProvider apiRuntimeProvider = new FrozenApiRegistrySet(
                contracts, managedContributions, legacyReservations, environmentKeys);

        return new NekoPluginRuntime(products, apiRuntimeProvider, managedApiImplementations);
    }

    static ScriptTypePredicate bindingPredicate(boolean client) {
        return client
                ? ScriptTypePredicate.any()
                : ScriptTypePredicate.exact(ScriptType.CLIENT).negate();
    }

    /// Registers and collects all extension points in topological order, returning a result container of `pointId -> artifact`.
    ///
    /// Full rebuild per bootstrap: extension point list (including built-in points) and accumulators are created new this round,
    /// neither extension point instances nor accumulators carry cross-round state -- consecutive bootstrap rounds (full reload) do not interfere.
    ///
    /// Execution order (ADR-0002): performs Kahn topological sort on all `dependsOn` and present `dependsOnOptional` edges during freeze
    /// (registration order used for same-level tie-breaking; built-in precedence is guaranteed by the graph root); fail-fast on cycles, printing the full path,
    /// and fail early on freeze if required dependency IDs are unregistered. Points with false environment predicates are skipped and recorded,
    /// allowing [NekoExtensionContext] to distinguish between "skipped" and "incomplete".
    ///
    /// @param ownerLabels plugin -> addon label (owner id or class name) used to attribute
    ///                    extension-registry failures to the causing addon; null-safe
    ///                    (a missing label falls back to the plugin class name)
    static Map<String, Object> collect(List<NekoJSPlugin> plugins,
                                        java.util.function.Function<NekoJSPlugin, String> ownerLabels,
                                        ScriptPropertyRegistry scriptProperties) {
        BootstrapContext context = new BootstrapContext(Platform.isClient());
        ExtensionRegistry registry = new ExtensionRegistry();
        // Register built-in extension points first through the same provider path so the root graph does not depend on plugin priority.
        ExtensionRegistry.ScopedRegistry builtinView = registry.scopedTo("nekojs:builtin-points");
        try {
            new NekoBuiltinPointsPlugin(scriptProperties, context.client(), plugin ->
                    plugin instanceof NekoCommonBuiltinPlugin ? "nekojs"
                            : (ownerLabels != null ? ownerLabels.apply(plugin) : null))
                    .registerPluginExtensionPoints(builtinView);
        } finally {
            builtinView.close();
        }
        for (NekoJSPlugin plugin : plugins) {
            if (plugin instanceof NekoExtensionProvider provider) {
                String label = ownerLabels != null ? ownerLabels.apply(plugin) : null;
                if (label == null) {
                    label = plugin.getClass().getName();
                }
                ExtensionRegistry.ScopedRegistry scoped = registry.scopedTo(label);
                try {
                    provider.registerPluginExtensionPoints(scoped);
                } finally {
                    scoped.close();
                }
            }
        }
        List<NekoExtensionPoint<?>> extensionPoints = registry.freeze();
        context.registeredIds(extensionPoints.stream()
                .map(NekoExtensionPoint::id)
                .collect(Collectors.toList()));

        Map<String, Object> products = new LinkedHashMap<>();
        for (NekoExtensionPoint<?> extensionPoint : extensionPoints) {
            if (!extensionPoint.isEnabled(context)) {
                context.markSkipped(extensionPoint.id());
                continue;
            }
            Object product = extensionPoint.collect(plugins, context);
            context.publish(extensionPoint.id(), product);
            products.put(extensionPoint.id(), product);
            registry.publishProduct(extensionPoint.id(), product);
        }
        return Collections.unmodifiableMap(products);
    }

    static List<LegacyGlobalReservation> buildLegacyReservations(Map<String, Object> products) {
        List<LegacyGlobalReservation> reservations = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Map<ScriptType, Map<String, Binding>> bindings = cast(products.get(BindingsPoint.ID));
        for (Map<String, Binding> typeBindings : bindings.values()) {
            for (Binding binding : typeBindings.values()) {
                String bindingName = binding.name();
                if (seen.add(bindingName)) {
                    String diagId = "global:" + bindingName + "#" + binding.valueType().getName();
                    reservations.add(new LegacyGlobalReservation(
                            bindingName, new ApiSymbolId("global", diagId)));
                }
            }
        }
        for (com.tkisor.nekojs.api.event.EventGroup group : EventsPoint.mergedEventGroups(products).values()) {
            if (seen.add(group.name())) {
                String diagId = "event-group:" + group.name();
                reservations.add(new LegacyGlobalReservation(
                        group.name(), new ApiSymbolId("global", diagId)));
            }
        }
        return List.copyOf(reservations);
    }

    private static List<EnvironmentKey> buildEnvironmentKeys() {
        List<EnvironmentKey> keys = new ArrayList<>();
        for (ScriptType type : ScriptType.values()) {
            keys.add(EnvironmentKey.current(type));
        }
        return List.copyOf(keys);
    }

    static Map<ScriptType, Map<String, Binding>> freezeBindings(ScriptTypedValue<? extends BindingRegistry> registries) {
        Map<ScriptType, Map<String, Binding>> globals = registries.stream()
                .collect(Collectors.toMap(BindingRegistry::scriptType, reg -> Map.copyOf(reg.viewRegistered())));
        var modules = registries.stream().flatMap(reg -> reg.moduleBindings().stream()).toList();
        return new BindingsPoint.Snapshot(globals, modules);
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object value) {
        return (T) value;
    }

    /// Bootstrap-owned handle implementation backed by volatile publication fields.
    private static final class HandleImpl<R> implements NekoExtensionHandle<R> {
        private final String pointId;
        private volatile boolean finished;
        private volatile R product;

        HandleImpl(String pointId) {
            this.pointId = pointId;
        }

        @Override
        public String pointId() {
            return pointId;
        }

        @Override
        public boolean isFinished() {
            return finished;
        }

        @Override
        public R result() {
            if (!finished) {
                throw new IllegalStateException(
                        "Plugin extension point '" + pointId + "' has not finished yet (bootstrap incomplete or point skipped)");
            }
            return product;
        }

        void publish(R product) {
            this.product = product;
            this.finished = true;
        }
    }

    /// Registration registry for a single bootstrap: registration window closes after freeze.
    private static final class ExtensionRegistry {
        private final Map<String, NekoExtensionPoint<?>> extensionPoints = new LinkedHashMap<>();
        private final Map<String, HandleImpl<Object>> handles = new LinkedHashMap<>();
        /// Extension point id to the label of the addon that registered it, so failure output can name the addon.
        private final Map<String, String> registrants = new LinkedHashMap<>();
        private boolean frozen;

        /// Registration view handed to a single provider: registrations and rule violations
        /// through this view carry that addon's label, and the view closes as soon as the
        /// provider callback returns or throws.
        ScopedRegistry scopedTo(String ownerLabel) {
            return new ScopedRegistry(ownerLabel);
        }

        private final class ScopedRegistry implements NekoExtensionRegistry {
            private final String ownerLabel;
            private boolean open = true;

            private ScopedRegistry(String ownerLabel) {
                this.ownerLabel = ownerLabel;
            }

            void close() {
                this.open = false;
            }

            @Override
            public <R> NekoExtensionHandle<R> register(NekoExtensionPoint<R> extensionPoint) {
                Objects.requireNonNull(extensionPoint, "extensionPoint");
                if (!open || frozen) {
                    throw new IllegalStateException("Plugin extension registration window for plugin '" + ownerLabel
                            + "' is closed; late registration of '" + extensionPoint.id()
                            + "' is rejected (the registration window is only open during registerPluginExtensionPoints)");
                }
                return ExtensionRegistry.this.register(extensionPoint, ownerLabel);
            }
        }

        <R> NekoExtensionHandle<R> register(NekoExtensionPoint<R> extensionPoint, String ownerLabel) {
            Objects.requireNonNull(extensionPoint, "extensionPoint");
            if (frozen) {
                throw new IllegalStateException("Plugin extension registry is frozen after bootstrap"
                        + " collection; registration of '" + extensionPoint.id() + "' is rejected");
            }
            if (extensionPoints.containsKey(extensionPoint.id())) {
                throw new IllegalArgumentException("Plugin extension point '" + extensionPoint.id()
                        + "' is already registered by plugin '" + registrants.get(extensionPoint.id())
                        + "'; duplicate registration by plugin '" + ownerLabel + "' is rejected");
            }
            extensionPoints.put(extensionPoint.id(), extensionPoint);
            registrants.put(extensionPoint.id(), ownerLabel);
            HandleImpl<R> handle = new HandleImpl<>(extensionPoint.id());
            @SuppressWarnings("unchecked")
            HandleImpl<Object> erased = (HandleImpl<Object>) handle;
            handles.put(extensionPoint.id(), erased);
            return handle;
        }

        List<NekoExtensionPoint<?>> freeze() {
            frozen = true;
            // ADR-0002 (1): Fail early on unregistered required dependency IDs (typos exposed before collection starts).
            // Optional dependencies (dependsOnOptional) do not trigger fail-early: a bootstrap missing the target
            // (e.g., common tests without version tree plugins) creates no edge and does not error.
            for (NekoExtensionPoint<?> point : extensionPoints.values()) {
                for (String depId : point.dependencies()) {
                    if (!extensionPoints.containsKey(depId)) {
                        throw new IllegalStateException("Plugin extension point '" + point.id()
                                + "' (registered by plugin '" + registrants.get(point.id())
                                + "') dependsOn unregistered point '" + depId + "' (typo?)");
                    }
                }
            }
            // ADR-0002: Kahn topological sort, same-level by registration order (registration order is only a stable tiebreaker, carries no dependency semantics);
            // fail-fast on cycles, error prints full path
            Map<String, Integer> inDegree = new LinkedHashMap<>();
            Map<String, List<String>> dependents = new LinkedHashMap<>();
            for (String id : extensionPoints.keySet()) {
                inDegree.put(id, 0);
                dependents.put(id, new ArrayList<>());
            }
            for (NekoExtensionPoint<?> point : extensionPoints.values()) {
                for (String depId : point.dependencies()) {
                    dependents.get(depId).add(point.id());
                    inDegree.merge(point.id(), 1, Integer::sum);
                }
                // Optional temporal dependency: build edges only if the other side is registered (equivalent to hard dependency if present, includes cycle detection)
                for (String depId : point.optionalDependencies()) {
                    if (extensionPoints.containsKey(depId)) {
                        dependents.get(depId).add(point.id());
                        inDegree.merge(point.id(), 1, Integer::sum);
                    }
                }
            }
            List<NekoExtensionPoint<?>> order = new ArrayList<>();
            java.util.Deque<String> ready = new java.util.ArrayDeque<>();
            for (String id : extensionPoints.keySet()) {
                if (inDegree.get(id) == 0) {
                    ready.add(id);
                }
            }
            while (!ready.isEmpty()) {
                String id = ready.poll();
                order.add(extensionPoints.get(id));
                for (String dependent : dependents.get(id)) {
                    if (inDegree.merge(dependent, -1, Integer::sum) == 0) {
                        ready.add(dependent);
                    }
                }
            }
            if (order.size() != extensionPoints.size()) {
                Set<String> remaining = new LinkedHashSet<>();
                for (String id : extensionPoints.keySet()) {
                    if (inDegree.get(id) > 0) {
                        remaining.add(id);
                    }
                }
                List<String> cycle = findCycle(remaining);
                List<String> formatted = cycle.stream()
                        .map(id -> id + " (by '" + registrants.get(id) + "')")
                        .toList();
                throw new IllegalStateException("Plugin extension point dependency cycle fail-fast: "
                        + String.join(" -> ", formatted));
            }
            return List.copyOf(order);
        }

        private List<String> findCycle(Set<String> remaining) {
            // 3-color DFS on dependency edges restricted to nodes left with inDegree > 0.
            // State: absent/0 = unvisited, 1 = on active path, 2 = fully explored.
            Map<String, Integer> state = new LinkedHashMap<>();
            List<String> path = new ArrayList<>();
            for (String start : remaining) {
                if (state.getOrDefault(start, 0) == 0) {
                    List<String> cycle = dfsCycle(start, remaining, state, path);
                    if (cycle != null) {
                        return cycle;
                    }
                }
            }
            throw new IllegalStateException("Topological sort incomplete without a detected cycle");
        }

        private List<String> dfsCycle(
                String node,
                Set<String> remaining,
                Map<String, Integer> state,
                List<String> path) {
            state.put(node, 1);
            path.add(node);
            NekoExtensionPoint<?> point = extensionPoints.get(node);
            for (String dep : point.dependencies()) {
                List<String> cycle = visitCycleEdge(dep, remaining, state, path);
                if (cycle != null) {
                    return cycle;
                }
            }
            for (String dep : point.optionalDependencies()) {
                List<String> cycle = visitCycleEdge(dep, remaining, state, path);
                if (cycle != null) {
                    return cycle;
                }
            }
            path.remove(path.size() - 1);
            state.put(node, 2);
            return null;
        }

        private List<String> visitCycleEdge(
                String target,
                Set<String> remaining,
                Map<String, Integer> state,
                List<String> path) {
            if (!remaining.contains(target)) {
                return null;
            }
            int targetState = state.getOrDefault(target, 0);
            if (targetState == 1) {
                int startIdx = path.indexOf(target);
                List<String> cycle = new ArrayList<>(path.size() - startIdx + 1);
                for (int i = startIdx; i < path.size(); i++) {
                    cycle.add(path.get(i));
                }
                cycle.add(target);
                return cycle;
            }
            if (targetState == 0) {
                return dfsCycle(target, remaining, state, path);
            }
            return null;
        }

        void publishProduct(String pointId, Object product) {
            HandleImpl<Object> handle = handles.get(pointId);
            if (handle == null) {
                throw new IllegalStateException("No handle for extension point '" + pointId + "'");
            }
            handle.publish(product);
        }
    }

    /// Collection context for a single bootstrap: environment flags, registered/skipped tracking,
    /// and the finished product table populated point-by-point.
    private static final class BootstrapContext implements NekoExtensionContext {
        private final boolean client;
        private final Map<String, Object> products = new LinkedHashMap<>();
        private final java.util.Set<String> registeredIds = new java.util.LinkedHashSet<>();
        private final java.util.Set<String> skippedIds = new java.util.LinkedHashSet<>();
        private final java.util.Set<String> finishedIds = new java.util.LinkedHashSet<>();

        BootstrapContext(boolean client) {
            this.client = client;
        }

        /// Records all registered extension point IDs after freeze (to distinguish "unregistered" from "incomplete").
        void registeredIds(java.util.Collection<String> ids) {
            registeredIds.addAll(ids);
        }

        /// Marks a point whose environment predicate returned false as skipped.
        void markSkipped(String pointId) {
            skippedIds.add(pointId);
        }

        @Override
        public boolean client() {
            return client;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R result(NekoExtensionPoint<R> point) {
            Objects.requireNonNull(point, "point");
            return (R) lookup(point.id());
        }

        @Override
        public <R> R result(String pointId, Class<R> type) {
            Objects.requireNonNull(type, "type");
            Object product = lookup(pointId);
            if (product == null) {
                return null;
            }
            return checkType(pointId, product, type);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R resultOrThrow(NekoExtensionPoint<R> point) {
            Objects.requireNonNull(point, "point");
            return (R) require(point.id());
        }

        @Override
        public <R> R resultOrThrow(String pointId, Class<R> type) {
            Objects.requireNonNull(type, "type");
            return checkType(pointId, require(pointId), type);
        }

        /// Optional dependency: returns null when the point is unregistered or skipped, and throws an
        /// ordering-violation error when it is registered but has not finished.
        private Object lookup(String pointId) {
            if (finishedIds.contains(pointId)) {
                return products.get(pointId);
            }
            if (!registeredIds.contains(pointId) || skippedIds.contains(pointId)) {
                return null;
            }
            throw new IllegalStateException("Data-dependency ordering violation: extension point '"
                    + pointId + "' is registered but has not finished yet. Declare dependsOn('"
                    + pointId + "') so the bootstrap topological order runs it first.");
        }

        /// Required dependency: any kind of absence throws an error that states the reason.
        private Object require(String pointId) {
            if (finishedIds.contains(pointId)) {
                return products.get(pointId);
            }
            if (!registeredIds.contains(pointId)) {
                throw new IllegalStateException("Required extension point '" + pointId
                        + "' is not registered in this bootstrap");
            }
            if (skippedIds.contains(pointId)) {
                throw new IllegalStateException("Required extension point '" + pointId
                        + "' is skipped in this environment (e.g. client-only on a dedicated server)");
            }
            throw new IllegalStateException("Required extension point '" + pointId
                    + "' has not finished yet; declare dependsOn('" + pointId + "')");
        }

        private <R> R checkType(String pointId, Object product, Class<R> type) {
            if (product == null) {
                return null;
            }
            if (!type.isInstance(product)) {
                throw new IllegalStateException("Plugin extension point '" + pointId
                        + "' product type mismatch: expected " + type.getName()
                        + " but was " + product.getClass().getName());
            }
            return type.cast(product);
        }

        void publish(String pointId, Object product) {
            products.put(pointId, product);
            finishedIds.add(pointId);
        }
    }
}
