package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;

import java.util.Map;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import java.util.AbstractMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The built-in {@code nekojs:events} extension point; a self-contained Point file (ADR-0001).
 * The registry merges same-owner source groups with disjoint events, preserving each event's
 * explicit module publications. Other owners are isolated. Source groups are not Script API globals.
 * These registration rules are separate from the Point's {@link MergePolicy#failFast} product merge policy.
 *
 * <p>The twin point {@code nekojs:client_events} ({@link ClientEventsPoint}) depends on this one.
 * This is the first built-in use of the V2 dependency semantics (ADR-0002).
 */
public final class EventsPoint {

    /** The extension point id; part of the observable contract. */
    public static final String ID = "nekojs:events";

    private EventsPoint() {
    }

    /** Explicit declaration form, collected the same way as overriding the matching NekoJSPlugin
     * hook: the plugin is collected by the {@code nekojs:events} extension point. */
    public interface Contributor extends NekoJSPlugin {

        /** Registers server event groups, such as {@code ServerEvents.*}/{@code PlayerEvents.*}. */
        default void registerEvents(EventGroupRegistry registry) {
        }
    }

    static Map<String, EventGroup> freezeEventGroups(EventGroupRegistry registry) {
        Map<String, EventGroup> view = registry.view();
        registry.sources().forEach(EventGroup::freeze);
        view.values().forEach(EventGroup::freeze);
        return new Snapshot(view, registry.moduleGroups(), registry.sources());
    }

    public static final class Snapshot extends AbstractMap<String, EventGroup> {
        private final Map<String, EventGroup> sourceIndex;
        private final List<ModuleEventGroup> modules;
        private final List<EventGroup> sources;
        Snapshot(Map<String, EventGroup> sourceIndex, List<ModuleEventGroup> modules,
                 List<EventGroup> sources) {
            this.sourceIndex = Map.copyOf(sourceIndex);
            this.modules = List.copyOf(modules);
            this.sources = List.copyOf(sources);
        }
        @Override public Set<Entry<String, EventGroup>> entrySet() { return sourceIndex.entrySet(); }
        public List<ModuleEventGroup> modules() { return modules; }
        public List<EventGroup> sources() { return sources; }
    }

    /**
     * Merged view of the event group products: a client process uses the client_events
     * product, which already includes the events product.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, EventGroup> mergedEventGroups(Map<String, Object> products) {
        Map<String, EventGroup> clientGroups = (Map<String, EventGroup>) products.get(ClientEventsPoint.ID);
        if (clientGroups != null) {
            return clientGroups;
        }
        Map<String, EventGroup> groups = (Map<String, EventGroup>) products.get(ID);
        if (groups == null) {
            throw new IllegalStateException("Extension point '" + ID + "' produced no product for this bootstrap");
        }
        return groups;
    }

    /// Extension point definition, registered by the [NekoBuiltinPointsPlugin] manifest.
    public static final NekoExtensionPoint<Map<String, EventGroup>> POINT =
            point(plugin -> PluginOwnerIds.resolve(null, plugin));

    static NekoExtensionPoint<Map<String, EventGroup>> point(
            Function<NekoJSPlugin, String> ownerResolver) {
        return NekoExtensionPoint.builder(ID)
                .initializer(context -> new EventGroupRegistry.Impl())
                .collector((plugin, accumulator) -> {
                    String owner = PluginOwnerIds.resolve(
                            ownerResolver != null ? ownerResolver.apply(plugin) : null, plugin);
                    plugin.registerEvents(accumulator.scopedTo(owner));
                })
                .finisher(EventsPoint::freezeEventGroups)
                .build();
    }
}
