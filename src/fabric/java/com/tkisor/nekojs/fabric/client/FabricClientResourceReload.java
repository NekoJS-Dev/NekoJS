package com.tkisor.nekojs.fabric.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.client.BlockModelGenerator;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.plugin.PluginGenerationHooks;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import com.tkisor.nekojs.wrapper.DataGeneratorJS;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;

import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/// Coordinates Fabric client script reloads (F3+T) and client asset/language generation during
/// `FabricDirectoryPackSource.openFull`, without introducing any extra Mixin.
///
/// Startup sequence on Fabric:
/// 1. `MixinClientRegistration#nekojs$loadBeforeOptions` loads initial `CLIENT` scripts and calls
///    [#markInitialScriptsLoaded()] before `PackRepository.openAllSelected()`.
/// 2. The first `openFull` runs [#postClientGeneration()] directly (skipping a redundant
///    `root.reload(CLIENT)`) so initial generated assets, default models, and lang files are ready
///    before `MultiPackResourceManager` enumerates resources.
/// 3. Subsequent `openFull` invocations (such as F3+T or resource-pack toggles) reload `CLIENT`
///    scripts and regenerate assets, default models, and lang files, unless invoked inside
///    [#runWithoutScriptReload(Runnable)] by a caller that already reloaded client scripts
///    (world-pack activation or remote pack sync).
public final class FabricClientResourceReload {
    private final Supplier<Path> assetsRootSupplier;
    private final Runnable reloadScripts;
    private final BiConsumer<String, Exception> errorRecorder;
    private final AtomicBoolean initialScriptsLoaded = new AtomicBoolean(false);
    private final AtomicBoolean initialGenerationDone = new AtomicBoolean(false);
    private final AtomicBoolean inProgress = new AtomicBoolean(false);
    private final ThreadLocal<Integer> scriptReloadSuppressedDepth = ThreadLocal.withInitial(() -> 0);

    /// Creates the production coordinator bound to the given runtime root supplier.
    public FabricClientResourceReload(Supplier<NekoRuntimeRoot> rootSupplier) {
        Objects.requireNonNull(rootSupplier, "rootSupplier");
        this.assetsRootSupplier = () -> NekoJSPaths.get().assets();
        this.reloadScripts = () -> {
            NekoRuntimeRoot root = rootSupplier.get();
            if (root != null) {
                root.reload(ScriptType.CLIENT);
            }
        };
        this.errorRecorder = (phase, error) -> {
            NekoRuntimeRoot root = rootSupplier.get();
            if (root != null) {
                root.errorTracker().recordCallbackError(ScriptType.CLIENT, phase, error);
            }
        };
    }

    /// Creates a coordinator with explicit collaborators for unit tests.
    public FabricClientResourceReload(
            Supplier<Path> assetsRootSupplier,
            Runnable reloadScripts,
            BiConsumer<String, Exception> errorRecorder) {
        this.assetsRootSupplier = Objects.requireNonNull(assetsRootSupplier, "assetsRootSupplier");
        this.reloadScripts = Objects.requireNonNull(reloadScripts, "reloadScripts");
        this.errorRecorder = Objects.requireNonNull(errorRecorder, "errorRecorder");
    }

    /// Marks that initial `CLIENT` scripts have finished loading and registered their listeners.
    public void markInitialScriptsLoaded() {
        initialScriptsLoaded.set(true);
    }

    /// Executes `action` while suppressing redundant `CLIENT` script reloads in [#onOpenFull()].
    /// Asset and language generation still runs so newly activated/deactivated pack scripts update
    /// generated client resources before the resource manager opens.
    public void runWithoutScriptReload(Runnable action) {
        int previous = scriptReloadSuppressedDepth.get();
        scriptReloadSuppressedDepth.set(previous + 1);
        try {
            action.run();
        } finally {
            if (previous == 0) {
                scriptReloadSuppressedDepth.remove();
            } else {
                scriptReloadSuppressedDepth.set(previous);
            }
        }
    }

    /// Invoked from `FabricDirectoryPackSource.openFull` for `PackType.CLIENT_RESOURCES`,
    /// immediately after `prepareItemAssets()` and before `MultiPackResourceManager` enumerates
    /// resources.
    public void onOpenFull() {
        if (!initialScriptsLoaded.get()) {
            return;
        }
        if (!inProgress.compareAndSet(false, true)) {
            NekoJS.LOGGER.debug("Skipping re-entrant Fabric client asset reload");
            return;
        }
        try {
            boolean firstGeneration = initialGenerationDone.compareAndSet(false, true);
            if (!firstGeneration && scriptReloadSuppressedDepth.get() == 0) {
                runClientScriptReload();
            }
            postClientGeneration();
        } finally {
            inProgress.set(false);
        }
    }

    private void runClientScriptReload() {
        NekoJS.LOGGER.debug("Detected client resource reload (F3 + T), reloading CLIENT scripts...");
        try {
            reloadScripts.run();
        } catch (Exception e) {
            NekoJS.LOGGER.error("CLIENT script reload (F3+T) failed", e);
            errorRecorder.accept("client_reload", e);
        }
    }

    private void postClientGeneration() {
        try {
            Path assets = assetsRootSupplier.get();
            DataGeneratorJS generator = new DataGeneratorJS(assets, "after_mods");
            PluginGenerationHooks.fireGenerateAssets(generator);
            FabricClientEventBindings.GENERATE_ASSETS.post(generator, "after_mods");
            BlockModelGenerator.generateDefaultModels(generator);
            BlockModelGenerator.generateSpawnEggModels(generator);
            var langs = PluginGenerationHooks.resolveGeneratedLangs(FabricClientEventBindings.LANG.registeredKeys());
            for (String lang : langs) {
                LangGeneratorJS langGenerator = new LangGeneratorJS(lang);
                PluginGenerationHooks.fireGenerateLang(langGenerator);
                FabricClientEventBindings.LANG.post(langGenerator, lang);
                langGenerator.writeTo(assets, lang);
            }
        } catch (Exception e) {
            NekoJS.LOGGER.error("Client asset generation failed", e);
            errorRecorder.accept("generate_assets", e);
        }
    }
}
