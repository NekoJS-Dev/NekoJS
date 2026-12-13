package com.tkisor.nekojs.client;

import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.core.plugin.PluginGenerationHooks;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;

import java.nio.file.Path;

public final class ClientLanguageGenerator {
    private ClientLanguageGenerator() {}

    /// Validates every language code before the first write. Scripts see each plugin's entries.
    public static void writeLanguages(Path assets, EventBusJS<LangGeneratorJS, String> langBus) {
        for (String lang : PluginGenerationHooks.resolveGeneratedLangs(langBus.registeredKeys())) {
            LangGeneratorJS generator = new LangGeneratorJS(lang);
            PluginGenerationHooks.fireGenerateLang(generator);
            langBus.post(generator, lang);
            generator.writeTo(assets, lang);
        }
    }
}
