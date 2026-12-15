package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;

import java.util.Map;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import java.util.List;
import java.util.function.Function;

/// Merges client groups into the event groups collected by [EventsPoint] on client runtimes.
/// Dedicated servers skip this point and use the original event groups.
public final class ClientEventsPoint {

    /** The extension point id; part of the observable contract. */
    public static final String ID = "nekojs:client_events";

    private ClientEventsPoint() {
    }

    /** Explicit declaration form, collected the same way as overriding the matching NekoJSPlugin
     * hook: the plugin is collected by the {@code nekojs:client_events} extension point. */
    public interface Contributor extends NekoJSPlugin {

        /** Registers client event groups, visible only in a client runtime, such as
         * {@code ClientEvents.*}. */
        default void registerClientEvents(EventGroupRegistry registry) {
        }
    }

    /// The extension point definition, registered by the [NekoBuiltinPointsPlugin] manifest.
    public static final NekoExtensionPoint<Map<String, EventGroup>> POINT =
            point(plugin -> PluginOwnerIds.resolve(null, plugin));

    static NekoExtensionPoint<Map<String, EventGroup>> point(
            Function<NekoJSPlugin, String> ownerResolver) {
        return NekoExtensionPoint.builder(ID)
                .clientOnly()
                .dependsOn(EventsPoint.POINT)
                .initializer(context -> {
                    EventGroupRegistry.Impl merged = new EventGroupRegistry.Impl();
                    Map<String, EventGroup> earlier = context.result(EventsPoint.POINT);
                    if (earlier != null) {
                        if (earlier instanceof EventsPoint.Snapshot snapshot) {
                            merged.inherit(new EventGroupRegistry() {
                                public void register(EventGroup group) { throw new UnsupportedOperationException(); }
                                public Map<String, EventGroup> view() { return earlier; }
                                public List<ModuleEventGroup> moduleGroups() { return snapshot.modules(); }
                                public List<EventGroup> sources() { return snapshot.sources(); }
                            });
                        } else {
                            earlier.values().forEach(merged::register);
                        }
                    }
                    return merged;
                })
                .collector((plugin, accumulator) -> {
                    String owner = PluginOwnerIds.resolve(
                            ownerResolver != null ? ownerResolver.apply(plugin) : null, plugin);
                    plugin.registerClientEvents(accumulator.scopedTo(owner));
                })
                .finisher(EventsPoint::freezeEventGroups)
                .build();
    }
}
