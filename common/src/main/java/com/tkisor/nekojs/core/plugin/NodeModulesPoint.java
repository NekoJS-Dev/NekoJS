package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NodeModuleRegister;
import com.tkisor.nekojs.api.plugin.Sealable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/// Collects CommonJS modules from plugins through the `nekojs:node_modules` hook.
/// [MergePolicy#firstWin] keeps the first source for each module ID and warns on duplicates.
public final class NodeModulesPoint {

    public static final String ID = "nekojs:node_modules";

    private static final Logger LOGGER = LoggerFactory.getLogger("nekojs.bootstrap");

    private static final MergePolicy POLICY = MergePolicy.firstWin();

    private NodeModulesPoint() {
    }

    /** Explicit declaration form: the plugin is collected by the {@code nekojs:node_modules}
     * extension point, the same as overriding the matching NekoJSPlugin hook. */
    public interface Contributor extends NekoJSPlugin {

        /// Registers custom JS modules in CommonJS style; scripts load them with
        /// `require('moduleId')`.
        ///
        /// Completion declarations are separate: register `declare module 'moduleId' {...}`
        /// through [TypeDocsRegister#registerManualDeclaration] on the `type_docs` point, and Probe
        /// writes it to `@manual/index.d.ts`.
        void registerNodeModules(NodeModuleRegister registry);
    }

    /// Taking a snapshot seals the bucket against further registrations.
    static final class Bucket implements NodeModuleRegister, Sealable {
        private final Map<String, String> modules = new LinkedHashMap<>();
        private boolean sealed;

        @Override
        public void register(String moduleId, String source) {
            register("plugin", moduleId, source);
        }

        NodeModuleRegister scopedTo(String contributor) {
            String label = Objects.requireNonNull(contributor, "contributor");
            return (moduleId, source) -> register(label, moduleId, source);
        }

        private void register(String contributor, String moduleId, String source) {
            if (sealed) {
                throw new IllegalStateException("扩展点 " + ID + " 已 finish，累积器密封，不可再收集");
            }
            Objects.requireNonNull(moduleId, "moduleId");
            Objects.requireNonNull(source, "source");
            if (modules.containsKey(moduleId) && !POLICY.resolveDuplicate(ID, contributor, moduleId, LOGGER)) {
                return;
            }
            modules.put(moduleId, source);
        }

        Map<String, String> snapshot() {
            sealed = true;
            return Collections.unmodifiableMap(new LinkedHashMap<>(modules));
        }

        @Override
        public void seal() {
            this.sealed = true;
        }
    }

    /// Extension point definition, registered by the [NekoBuiltinPointsPlugin] manifest
    /// through the same provider path that third-party plugins use.
    public static final NekoExtensionPoint<Map<String, String>> POINT =
            point(plugin -> plugin.getClass().getName());

    static NekoExtensionPoint<Map<String, String>> point(Function<NekoJSPlugin, String> ownerResolver) {
        return NekoExtensionPoint.builder(ID)
                .initializer(context -> new Bucket())
                .collector((plugin, bucket) -> {
                    String resolved = ownerResolver != null ? ownerResolver.apply(plugin) : null;
                    String contributor = resolved != null && !resolved.isBlank()
                            ? resolved : plugin.getClass().getName();
                    plugin.registerNodeModules(bucket.scopedTo(contributor));
                })
                .finisher(Bucket::snapshot)
                .build();
    }
}
