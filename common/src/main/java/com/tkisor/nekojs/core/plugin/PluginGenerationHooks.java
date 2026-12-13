package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.wrapper.DataGenerationBatch;
import com.tkisor.nekojs.wrapper.DataGeneratorJS;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/// Plugins contribute to the same generator before script events run.
/// A plugin exception is logged without preventing later plugins from running.
public final class PluginGenerationHooks {
    private PluginGenerationHooks() {}

    public static void fireGenerateData(DataGeneratorJS generator) {
        fire("generateData", ScriptType.SERVER, generator, NekoJSPlugin::generateData);
    }

    /// Collects data from plugins and then scripts into one [DataGenerationBatch].
    /// An exception escaping `scriptEvent` or a validation failure prevents publication.
    /// Failed candidates remain available for diagnostics until the next batch for that stage.
    ///
    /// @param dataRoot pack-visible data root, e.g. `<gameDir>/nekojs/data`
    /// @param stage dispatch key for the script event, e.g. `after_mods`
    /// @param scriptEvent posts the script event with the shared generator
    public static DataGenerationBatch.PublishResult runGenerateData(
            Path dataRoot, String stage, Consumer<DataGeneratorJS> scriptEvent) throws IOException {
        DataGenerationBatch batch = DataGenerationBatch.open(dataRoot, stage);
        DataGeneratorJS generator = batch.generator();
        fire("generateData", ScriptType.SERVER, generator, (plugin, gen) -> {
            batch.setContributor("plugin:" + plugin.getClass().getName());
            try {
                plugin.generateData(gen);
            } finally {
                batch.setContributor(null);
            }
        });
        batch.setContributor("script");
        try {
            scriptEvent.accept(generator);
        } finally {
            batch.setContributor(null);
        }
        return batch.publish();
    }

    public static void fireGenerateAssets(DataGeneratorJS generator) {
        fire("generateAssets", ScriptType.CLIENT, generator, NekoJSPlugin::generateAssets);
    }

    public static void fireGenerateLang(LangGeneratorJS generator) {
        fire("generateLang", ScriptType.CLIENT, generator, NekoJSPlugin::generateLang);
    }

    /// Returns distinct plugin and script language codes in lexicographic order.
    /// A null script collection means no listeners. A null plugin declaration or any
    /// invalid code rejects the batch before files are written. If `generatedLangs()`
    /// throws an exception, only that plugin's declarations are skipped.
    public static List<String> resolveGeneratedLangs(Collection<String> scriptRegisteredLangs) {
        TreeSet<String> langs = new TreeSet<>();
        List<String> violations = new ArrayList<>();

        for (NekoJSPlugin plugin : NekoJSBasePluginManager.getPlugins()) {
            Collection<String> declared;
            try {
                declared = plugin.generatedLangs();
            } catch (Exception e) {
                ScriptTypeEnv.logger(ScriptType.CLIENT)
                        .error("generatedLangs hook failed for " + plugin.getClass().getName()
                                + "; its language declarations are skipped", e);
                continue;
            }
            if (declared == null) {
                violations.add(plugin.getClass().getName() + ": null");
                continue;
            }
            for (String lang : declared) {
                if (!LangGeneratorJS.isValidLangCode(lang)) {
                    violations.add(plugin.getClass().getName() + ": " + lang);
                } else {
                    langs.add(lang);
                }
            }
        }

        if (scriptRegisteredLangs != null) {
            for (String lang : scriptRegisteredLangs) {
                if (!LangGeneratorJS.isValidLangCode(lang)) {
                    violations.add("script lang listener: " + lang);
                } else {
                    langs.add(lang);
                }
            }
        }

        if (!violations.isEmpty()) {
            throw new IllegalStateException(
                    "Invalid generated language code(s); rejecting the whole language batch before any"
                            + " lang file is written: " + String.join(", ", violations));
        }
        return List.copyOf(langs);
    }

    private static <G> void fire(String hook, ScriptType env, G generator,
            BiConsumer<NekoJSPlugin, G> call) {
        for (NekoJSPlugin plugin : NekoJSBasePluginManager.getPlugins()) {
            try {
                call.accept(plugin, generator);
            } catch (Exception e) {
                ScriptTypeEnv.logger(env).error(hook + " hook failed for " + plugin.getClass().getName(), e);
            }
        }
    }
}
