package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.Sealable;
import com.tkisor.nekojs.api.recipe.RecipeSchemaRegister;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Built-in extension point {@code nekojs:recipe_schemas}. The merge policy is
 * {@link MergePolicy#firstWin}: the first entry for a {@code (namespace, type)} pair wins and
 * the later entry logs a warning.
 */
public final class RecipeSchemasPoint {

    /** Extension point id. */
    public static final String ID = "nekojs:recipe_schemas";

    private static final Logger LOGGER = LoggerFactory.getLogger("nekojs.bootstrap");
    private static final MergePolicy POLICY = MergePolicy.firstWin();

    private RecipeSchemasPoint() {
    }

    /** Explicit declaration form: the plugin is collected by the {@code nekojs:recipe_schemas} extension point, the
     * same result as overriding the matching NekoJSPlugin hook directly. */
    public interface Contributor extends NekoJSPlugin {

        /** Registers a recipe schema override. The first entry for a {@code (namespace, type)} pair wins. */
        default void registerRecipeSchemas(RecipeSchemaRegister registry) {
        }
    }

    /** Accumulator: the first entry for a {@code (namespace, type)} pair wins and a warning is logged. It
     * is sealed after snapshot. */
    static final class Bucket implements RecipeSchemaRegister, Sealable {
        private final Map<String, Map<String, RecipeTypeDefinition>> overrides = new LinkedHashMap<>();
        private boolean sealed;

        @Override
        public void register(String namespace, String type, RecipeTypeDefinition schema) {
            register("plugin", namespace, type, schema);
        }

        RecipeSchemaRegister scopedTo(String contributor) {
            String label = Objects.requireNonNull(contributor, "contributor");
            return (namespace, type, schema) -> register(label, namespace, type, schema);
        }

        private void register(String contributor, String namespace, String type, RecipeTypeDefinition schema) {
            if (sealed) {
                throw new IllegalStateException("扩展点 " + ID + " 已 finish，累积器密封，不可再收集");
            }
            Objects.requireNonNull(namespace, "namespace");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(schema, "schema");
            if (!Objects.equals(namespace, schema.namespace()) || !Objects.equals(type, schema.name())) {
                throw new IllegalArgumentException(
                        "Recipe schema key mismatch: registered as '" + namespace + ":" + type
                                + "' but schema defines '" + schema.namespace() + ":" + schema.name() + "'");
            }
            String key = namespace + ":" + type;
            Map<String, RecipeTypeDefinition> inner =
                    overrides.computeIfAbsent(namespace, ignored -> new LinkedHashMap<>());
            if (inner.containsKey(type) && !POLICY.resolveDuplicate(ID, contributor, key, LOGGER)) {
                return;
            }
            inner.put(type, schema);
        }

        Map<String, Map<String, RecipeTypeDefinition>> snapshot() {
            sealed = true;
            Map<String, Map<String, RecipeTypeDefinition>> copy = new LinkedHashMap<>();
            for (var entry : overrides.entrySet()) {
                copy.put(entry.getKey(), Map.copyOf(entry.getValue()));
            }
            return Collections.unmodifiableMap(copy);
        }

        @Override
        public void seal() {
            this.sealed = true;
        }
    }

    /// The extension point definition, registered from the [NekoBuiltinPointsPlugin] list.
    public static final NekoExtensionPoint<Map<String, Map<String, RecipeTypeDefinition>>> POINT =
            point(plugin -> plugin.getClass().getName());

    static NekoExtensionPoint<Map<String, Map<String, RecipeTypeDefinition>>> point(
            Function<NekoJSPlugin, String> ownerResolver) {
        return NekoExtensionPoint.builder(ID)
                .initializer(context -> new Bucket())
                .collector((plugin, bucket) -> {
                    String resolved = ownerResolver != null ? ownerResolver.apply(plugin) : null;
                    String contributor = resolved != null && !resolved.isBlank()
                            ? resolved : plugin.getClass().getName();
                    plugin.registerRecipeSchemas(bucket.scopedTo(contributor));
                })
                .finisher(Bucket::snapshot)
                .build();
    }
}
