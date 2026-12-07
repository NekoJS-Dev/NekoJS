package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.PluginLifecycleRegister;
import com.tkisor.nekojs.api.plugin.Sealable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// Built-in extension point `nekojs:lifecycle`, self-contained in this file. Collects five
/// lifecycle hook lists without keyed conflicts.
public final class LifecyclePoint {

    /** Extension point id; tests and diagnostics depend on this value. */
    public static final String ID = "nekojs:lifecycle";

    private LifecyclePoint() {
    }

    /// Explicit declaration form: the plugin is collected by the `nekojs:lifecycle` extension
    /// point, with the same effect as overriding the matching [NekoJSPlugin] hook.
    public interface Contributor extends NekoJSPlugin {

        /// Registers additional lifecycle hooks. The five convenience callbacks (`init`,
        /// `initStartup`, `afterInit`, `beforeScriptsLoaded`, `afterScriptsLoaded`) are always
        /// registered by `LifecyclePoint` before this method runs.
        default void registerLifecycleHooks(PluginLifecycleRegister registry) {
        }
    }

    record LifecycleHooks(
            List<Runnable> init,
            List<Runnable> initStartup,
            List<Runnable> afterInit,
            List<Consumer<ScriptType>> beforeScriptsLoaded,
            List<Consumer<ScriptType>> afterScriptsLoaded) {
        LifecycleHooks {
            init = List.copyOf(init);
            initStartup = List.copyOf(initStartup);
            afterInit = List.copyOf(afterInit);
            beforeScriptsLoaded = List.copyOf(beforeScriptsLoaded);
            afterScriptsLoaded = List.copyOf(afterScriptsLoaded);
        }
    }

    /** Accumulator: the five hook lists. It seals after the snapshot. */
    static final class Bucket implements PluginLifecycleRegister, Sealable {
        private final List<Runnable> initHooks = new ArrayList<>();
        private final List<Runnable> initStartupHooks = new ArrayList<>();
        private final List<Runnable> afterInitHooks = new ArrayList<>();
        private final List<Consumer<ScriptType>> beforeScriptsLoadedHooks = new ArrayList<>();
        private final List<Consumer<ScriptType>> afterScriptsLoadedHooks = new ArrayList<>();
        private boolean sealed;

        private void checkSealed() {
            if (sealed) {
                throw new IllegalStateException("扩展点 " + ID + " 已 finish，累积器密封，不可再收集");
            }
        }

        @Override
        public void onInit(Runnable hook) {
            checkSealed();
            initHooks.add(Objects.requireNonNull(hook, "hook"));
        }

        @Override
        public void onInitStartup(Runnable hook) {
            checkSealed();
            initStartupHooks.add(Objects.requireNonNull(hook, "hook"));
        }

        @Override
        public void onAfterInit(Runnable hook) {
            checkSealed();
            afterInitHooks.add(Objects.requireNonNull(hook, "hook"));
        }

        @Override
        public void onBeforeScriptsLoaded(Consumer<ScriptType> hook) {
            checkSealed();
            beforeScriptsLoadedHooks.add(Objects.requireNonNull(hook, "hook"));
        }

        @Override
        public void onAfterScriptsLoaded(Consumer<ScriptType> hook) {
            checkSealed();
            afterScriptsLoadedHooks.add(Objects.requireNonNull(hook, "hook"));
        }

        LifecycleHooks snapshot() {
            sealed = true;
            return new LifecycleHooks(initHooks, initStartupHooks, afterInitHooks,
                    beforeScriptsLoadedHooks, afterScriptsLoadedHooks);
        }

        @Override
        public void seal() {
            this.sealed = true;
        }
    }

    /// Extension point definition, registered by the [NekoBuiltinPointsPlugin] manifest.
    public static final NekoExtensionPoint<LifecycleHooks> POINT =
            NekoExtensionPoint.builder(ID)
                    .initializer(context -> new Bucket())
                    .collector((plugin, bucket) -> {
                        bucket.onInit(plugin::init);
                        bucket.onInitStartup(plugin::initStartup);
                        bucket.onAfterInit(plugin::afterInit);
                        bucket.onBeforeScriptsLoaded(plugin::beforeScriptsLoaded);
                        bucket.onAfterScriptsLoaded(plugin::afterScriptsLoaded);
                        plugin.registerLifecycleHooks(bucket);
                    })
                    .finisher(Bucket::snapshot)
                    .build();
}
