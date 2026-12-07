package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.Sealable;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleRegister;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// Built-in extension point `nekojs:recipe_lifecycle`. Collects recipe lifecycle hook lists
/// without keyed conflicts.
public final class RecipeLifecyclePoint {

    /** Extension point id. */
    public static final String ID = "nekojs:recipe_lifecycle";

    private RecipeLifecyclePoint() {
    }

    /// Explicit declaration form: the plugin is collected by the `nekojs:recipe_lifecycle`
    /// extension point, with the same effect as overriding the matching [NekoJSPlugin] hook directly.
    public interface Contributor extends NekoJSPlugin {

        /// Registers additional recipe lifecycle hooks. The convenience callbacks
        /// `beforeRecipeLoading` and `afterRecipes` are always registered by `RecipeLifecyclePoint`
        /// before this method runs.
        default void registerRecipeLifecycleHooks(RecipeLifecycleRegister registry) {
        }
    }

    record RecipeLifecycleHooks(
            List<Consumer<RecipeLifecycleContext>> beforeRecipeLoading,
            List<Consumer<RecipeLifecycleContext>> afterRecipes) {
        RecipeLifecycleHooks {
            beforeRecipeLoading = List.copyOf(beforeRecipeLoading);
            afterRecipes = List.copyOf(afterRecipes);
        }
    }

    /** Accumulator holding the two hook lists. It is sealed after snapshot. */
    static final class Bucket implements RecipeLifecycleRegister, Sealable {
        private final List<Consumer<RecipeLifecycleContext>> beforeRecipeLoadingHooks = new ArrayList<>();
        private final List<Consumer<RecipeLifecycleContext>> afterRecipesHooks = new ArrayList<>();
        private boolean sealed;

        @Override
        public void beforeRecipeLoading(Consumer<RecipeLifecycleContext> hook) {
            checkSealed();
            beforeRecipeLoadingHooks.add(Objects.requireNonNull(hook, "hook"));
        }

        @Override
        public void afterRecipes(Consumer<RecipeLifecycleContext> hook) {
            checkSealed();
            afterRecipesHooks.add(Objects.requireNonNull(hook, "hook"));
        }

        private void checkSealed() {
            if (sealed) {
                throw new IllegalStateException("扩展点 " + ID + " 已 finish，累积器密封，不可再收集");
            }
        }

        RecipeLifecycleHooks snapshot() {
            sealed = true;
            return new RecipeLifecycleHooks(beforeRecipeLoadingHooks, afterRecipesHooks);
        }

        @Override
        public void seal() {
            this.sealed = true;
        }
    }

    /// The extension point definition, registered from the [NekoBuiltinPointsPlugin] list.
    public static final NekoExtensionPoint<RecipeLifecycleHooks> POINT =
            NekoExtensionPoint.builder(ID)
                    .initializer(context -> new Bucket())
                    .collector((plugin, bucket) -> {
                        bucket.beforeRecipeLoading(plugin::beforeRecipeLoading);
                        bucket.afterRecipes(plugin::afterRecipes);
                        plugin.registerRecipeLifecycleHooks(bucket);
                    })
                    .finisher(Bucket::snapshot)
                    .build();
}
