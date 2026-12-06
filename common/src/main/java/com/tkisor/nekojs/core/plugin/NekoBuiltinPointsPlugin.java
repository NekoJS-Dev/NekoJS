package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

/// Registers all 15 built-in extension points through the same [NekoExtensionProvider] path that
/// third-party plugins use. This manifest is the explicit index of built-in points: adding one
/// means a self-contained point file plus one line here.
///
/// **Built-ins run first:** bootstrap calls this plugin before any third-party provider callback
/// so it does not depend on plugin priority and a third-party plugin cannot get in ahead of it.
/// The bootstrap constructs this class directly instead of discovering it via `@RegisterNekoJSPlugin`.
///
/// Two points close over per-bootstrap state (`script_properties` and `bindings`): their values
/// arrive as constructor arguments, and registration builds those points through static factories.
public final class NekoBuiltinPointsPlugin implements NekoJSPlugin, NekoExtensionProvider {

    private final ScriptPropertyRegistry scriptProperties;
    private final boolean client;
    private final java.util.function.Function<NekoJSPlugin, String> owners;

    public NekoBuiltinPointsPlugin(ScriptPropertyRegistry scriptProperties, boolean client) {
        this(scriptProperties, client, plugin -> PluginOwnerIds.resolve(null, plugin));
    }

    NekoBuiltinPointsPlugin(ScriptPropertyRegistry scriptProperties, boolean client,
                            java.util.function.Function<NekoJSPlugin, String> owners) {
        this.scriptProperties = scriptProperties;
        this.client = client;
        this.owners = owners;
    }

    @Override
    public void registerPluginExtensionPoints(NekoExtensionRegistry registry) {
        registry.register(ScriptCompilersPoint.POINT);
        registry.register(ScriptPreflightsPoint.POINT);
        registry.register(ScriptPropertiesPoint.point(scriptProperties));
        registry.register(BindingsPoint.point(client, owners));
        registry.register(AdaptersPoint.POINT);
        registry.register(TypeDocsPoint.POINT);
        registry.register(NodeTypeDocsPoint.POINT);
        registry.register(NodeModulesPoint.point(owners));
        registry.register(EventsPoint.point(owners));
        registry.register(ClientEventsPoint.point(owners));
        registry.register(RecipeNamespacesPoint.point(owners));
        registry.register(RecipeSchemasPoint.point(owners));
        registry.register(RecipeLifecyclePoint.POINT);
        registry.register(LifecyclePoint.POINT);
        registry.register(ProbeBackendsPoint.POINT);
    }
}
