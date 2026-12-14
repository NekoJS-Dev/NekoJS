package com.tkisor.nekojs.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.plugin.PluginGenerationHooks;
import com.tkisor.nekojs.wrapper.DataGenerationBatch;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

public final class ClientLanguageGenerator {
    private static final String PACK_LANG = "nekojs_generated/lang/";

    private ClientLanguageGenerator() {}

    /// Collect all locales before updating either the merged export or the current pack layer.
    public static void writeLanguages(Path assets, EventBusJS<LangGeneratorJS, String> langBus) {
        var translations = new TreeMap<String, Map<String, String>>();
        for (String lang : PluginGenerationHooks.resolveGeneratedLangs(langBus.registeredKeys())) {
            LangGeneratorJS generator = new LangGeneratorJS(lang);
            PluginGenerationHooks.fireGenerateLang(generator);
            if (!langBus.postChecked(generator)) return;
            var entries = generator.entries();
            if (!entries.isEmpty()) translations.put(lang, new TreeMap<>(entries));
        }

        translations.forEach((lang, entries) -> {
            var export = new LangGeneratorJS(lang);
            export.addAll(entries);
            export.writeTo(assets, lang);
        });
        try {
            publish(assets, translations);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not publish generated client translations", failure);
        }
    }

    /// A missing listener clears its previous translation layer. The batch skips unowned or edited files.
    private static void publish(Path assets, Map<String, Map<String, String>> translations) throws IOException {
        Path directory = assets.resolve(PACK_LANG);
        if (!NekoJSPaths.isInside(directory, assets)) throw new IOException("Language directory outside assets");
        if (Files.isDirectory(directory)) {
            try (var files = Files.newDirectoryStream(directory, "*.json")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    String lang = name.substring(0, name.length() - ".json".length());
                    if (LangGeneratorJS.isValidLangCode(lang)) translations.putIfAbsent(lang, Map.of());
                }
            }
        }
        if (translations.isEmpty()) return;
        var batch = DataGenerationBatch.open(assets, "client_lang");
        translations.forEach((lang, entries) -> batch.generator().json(PACK_LANG + lang + ".json", entries));
        var skipped = batch.publish().skippedUserFiles();
        if (!skipped.isEmpty()) NekoJS.LOGGER.warn("Preserved user-managed translation files: {}", skipped);
    }
}
