package com.tkisor.nekojs.client;

import com.google.gson.JsonObject;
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

    /// Keep the merged export for callers of LangGeneratorJS, but mount only this generation's keys.
    public static void writeLanguages(Path assets, EventBusJS<LangGeneratorJS, String> langBus) {
        var translations = new TreeMap<String, JsonObject>();
        for (String lang : PluginGenerationHooks.resolveGeneratedLangs(langBus.registeredKeys())) {
            LangGeneratorJS generator = new LangGeneratorJS(lang);
            PluginGenerationHooks.fireGenerateLang(generator);
            langBus.post(generator, lang);
            generator.writeTo(assets, lang);
            var entries = generator.entries();
            if (entries.isEmpty()) continue;
            var json = new JsonObject();
            new TreeMap<>(entries).forEach(json::addProperty);
            translations.put(lang, json);
        }
        try {
            publish(assets, translations);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not publish generated client translations", failure);
        }
    }

    /// A missing listener clears its previous translation layer. The batch skips unowned or edited files.
    private static void publish(Path assets, Map<String, JsonObject> translations) throws IOException {
        Path directory = assets.resolve(PACK_LANG);
        if (!NekoJSPaths.isInside(directory, assets)) throw new IOException("Language directory outside assets");
        if (Files.isDirectory(directory)) {
            try (var files = Files.newDirectoryStream(directory, "*.json")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    String lang = name.substring(0, name.length() - ".json".length());
                    if (LangGeneratorJS.isValidLangCode(lang)) translations.putIfAbsent(lang, new JsonObject());
                }
            }
        }
        if (translations.isEmpty()) return;
        var batch = DataGenerationBatch.open(assets, "client_lang");
        translations.forEach((lang, json) -> batch.generator().json(PACK_LANG + lang + ".json", json.toString()));
        var skipped = batch.publish().skippedUserFiles();
        if (!skipped.isEmpty()) NekoJS.LOGGER.warn("Preserved user-managed translation files: {}", skipped);
    }
}
