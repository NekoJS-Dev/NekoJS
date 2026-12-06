package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.Sealable;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Built-in extension point {@code nekojs:recipe_namespaces}. The merge policy is
 * {@link MergePolicy#failFast}: a namespace conflict throws immediately.
 */
public final class RecipeNamespacesPoint {

    /** Extension point id. */
    public static final String ID = "nekojs:recipe_namespaces";

    private static final Logger LOGGER = LoggerFactory.getLogger("nekojs.bootstrap");
    private static final MergePolicy POLICY = MergePolicy.failFast();

    private RecipeNamespacesPoint() {
    }

    /** Explicit declaration form: the plugin is collected by the {@code nekojs:recipe_namespaces} extension point, the
     * same result as overriding the matching NekoJSPlugin hook directly. */
    public interface Contributor extends NekoJSPlugin {

        /** Registers the Java handler for a recipe namespace. It implements the methods behind
         * {@code event.recipes.<namespace>.<method>(...)}. */
        default void registerRecipeNamespaces(RecipeNamespaceRegister registry) {
        }
    }

    /** Accumulator: a namespace conflict fails fast; it is sealed after snapshot. */
    static final class Bucket implements RecipeNamespaceRegister, Sealable {
        private final Map<String, RecipeNamespaceEntry> namespaces = new LinkedHashMap<>();
        private boolean sealed;

        @Override
        public void register(RecipeNamespaceEntry entry) {
            register("plugin", entry);
        }

        RecipeNamespaceRegister scopedTo(String contributor) {
            String label = Objects.requireNonNull(contributor, "contributor");
            return new RecipeNamespaceRegister() {
                @Override
                public <C> void register(RecipeNamespaceEntry entry) {
                    Bucket.this.register(label, entry);
                }
            };
        }

        private void register(String contributor, RecipeNamespaceEntry entry) {
            if (sealed) {
                throw new IllegalStateException("扩展点 " + ID + " 已 finish，累积器密封，不可再收集");
            }
            Objects.requireNonNull(entry, "entry");
            if (namespaces.containsKey(entry.namespace())
                    && !POLICY.resolveDuplicate(ID, contributor, entry.namespace(), LOGGER)) {
                return;
            }
            namespaces.put(entry.namespace(), entry);
        }

        Map<String, RecipeNamespaceEntry> snapshot() {
            sealed = true;
            return Collections.unmodifiableMap(new LinkedHashMap<>(namespaces));
        }

        @Override
        public void seal() {
            this.sealed = true;
        }
    }

    /// The extension point definition, registered from the [NekoBuiltinPointsPlugin] list.
    public static final NekoExtensionPoint<Map<String, RecipeNamespaceEntry>> POINT =
            point(plugin -> plugin.getClass().getName());

    static NekoExtensionPoint<Map<String, RecipeNamespaceEntry>> point(
            Function<NekoJSPlugin, String> ownerResolver) {
        return NekoExtensionPoint.builder(ID)
                .initializer(context -> new Bucket())
                .collector((plugin, bucket) -> {
                    String resolved = ownerResolver != null ? ownerResolver.apply(plugin) : null;
                    String contributor = resolved != null && !resolved.isBlank()
                            ? resolved : plugin.getClass().getName();
                    plugin.registerRecipeNamespaces(bucket.scopedTo(contributor));
                })
                .finisher(Bucket::snapshot)
                .build();
    }
}
