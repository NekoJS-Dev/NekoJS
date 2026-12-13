package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;

/// Appends Node module declarations in plugin order.
public final class NodeTypeDocsPoint {

    public static final String ID = "nekojs:node_type_docs";

    private NodeTypeDocsPoint() {
    }

    public interface Contributor extends NekoJSPlugin {

        /// Registers declarations for `node:` modules. The `node_modules` point supplies their implementations.
        default void registerNodeTypeDocs(TypeDocsRegister registry) {
        }
    }

    /// Extension point definition, registered by the [NekoBuiltinPointsPlugin] manifest.
    public static final NekoExtensionPoint<TypeDocsPoint.TypeDocsSnapshot> POINT =
            NekoExtensionPoint.builder(ID)
                    .initializer(context -> new TypeDocsPoint.Bucket())
                    .collector(NekoJSPlugin::registerNodeTypeDocs)
                    .finisher(TypeDocsPoint.Bucket::snapshot)
                    .build();
}
