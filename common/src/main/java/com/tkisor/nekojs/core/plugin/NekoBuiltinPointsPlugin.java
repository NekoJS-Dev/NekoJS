package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import java.util.function.Function;

/// Registers built-in points before third-party [NekoExtensionProvider] callbacks,
/// regardless of plugin priority. State such as script properties belongs to this bootstrap.
public final class NekoBuiltinPointsPlugin implements NekoJSPlugin, NekoExtensionProvider {

    private final ScriptPropertyRegistry scriptProperties;
    private final boolean client;
    private final Function<NekoJSPlugin, String> owners;

    public NekoBuiltinPointsPlugin(ScriptPropertyRegistry scriptProperties, boolean client) {
        this(scriptProperties, client, plugin -> PluginOwnerIds.resolve(null, plugin));
    }

    NekoBuiltinPointsPlugin(ScriptPropertyRegistry scriptProperties, boolean client,
                            Function<NekoJSPlugin, String> owners) {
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
