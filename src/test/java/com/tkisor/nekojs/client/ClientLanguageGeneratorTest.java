package com.tkisor.nekojs.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.api.event.DispatchEventBus;
import com.tkisor.nekojs.api.event.DispatchKey;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientLanguageGeneratorTest {
    private static final String CODE = "fr_fr";
    private final DispatchEventBus<LangGeneratorJS, String> listeners =
            DispatchEventBus.create(LangGeneratorJS.class, DispatchKey.of(String.class, LangGeneratorJS::getLang));
    private final EventBusJS<LangGeneratorJS, String> bus = new EventBusJS<>(listeners);
    private Path root;
    private Path assets;
    private Path output;

    @BeforeAll
    static void init() {
        try {
            Platform.instance();
        } catch (IllegalStateException missing) {
            Platform.init(new IPlatform() {
                @Override public boolean isClient() { return true; }
                @Override public boolean isDevelopment() { return true; }
                @Override public String getMcVersion() { return "0.0.0"; }
                @Override public Path getGameDir() { return TestGameDirs.unique("nekojs-client-lang"); }
                @Override public Map<String, IModInfo> getMods() { return Map.of(); }
                @Override public IModInfo getInfo(String id) { return null; }
                @Override public String getLoaderId() { return "test"; }
                @Override public String getLoaderVersion() { return "0"; }
            });
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createTempDirectory(Files.createDirectories(Platform.getGameDir()), "client-lang-");
        assets = root.resolve("assets");
        output = assets.resolve("nekojs_generated/lang/fr_fr.json");
    }

    @AfterEach
    void cleanUp() throws IOException {
        try (var files = Files.walk(root)) {
            for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    private JsonObject reload() throws IOException {
        ClientLanguageGenerator.writeLanguages(assets, bus);
        return JsonParser.parseString(Files.readString(output)).getAsJsonObject();
    }

    @Test
    void nativeTranslationsTrackTheCurrentGenerationWithoutReplayingTheMergedExport() throws IOException {
        var first = listeners.listen(CODE, lang -> {
            lang.add("item.demo.name", "First");
            lang.add("item.demo.old", "Old");
        });
        assertEquals("First", reload().get("item.demo.name").getAsString());

        listeners.unregister(first);
        var second = listeners.listen(CODE, lang -> lang.add("item.demo.name", "Second"));
        var changed = reload();
        assertEquals("Second", changed.get("item.demo.name").getAsString());
        assertFalse(changed.has("item.demo.old"));
        assertTrue(Files.readString(assets.resolve("lang/fr_fr.json")).contains("item.demo.old"));

        listeners.unregister(second);
        assertFalse(reload().has("item.demo.name"));
    }

    @Test
    void failingListenerDoesNotRetireThePreviousLanguage() throws IOException {
        var first = listeners.listen(CODE, lang -> lang.add("demo", "Stable"));
        var stable = reload();
        listeners.unregister(first);
        var failed = listeners.listen(CODE, lang -> {
            throw new IllegalStateException("Language callback failed");
        });
        assertEquals(stable, reload());

        listeners.unregister(failed);
        listeners.listen(CODE, lang -> lang.add("demo", "Recovered"));
        assertEquals("Recovered", reload().get("demo").getAsString());
    }

    @Test
    void partialFailurePreservesBothOutputsForEveryLocale() throws IOException {
        var english = listeners.listen("en_us", lang -> lang.add("demo", "First"));
        var french = listeners.listen(CODE, lang -> lang.add("demo", "Premier"));
        reload();
        listeners.unregister(english);
        listeners.unregister(french);
        listeners.listen("en_us", lang -> lang.add("demo", "Second"));
        listeners.listen(CODE, lang -> {
            lang.add("demo", "Partial");
            throw new IllegalStateException("Language callback failed");
        });

        assertEquals("Premier", reload().get("demo").getAsString());
        assertEquals("First", translation(output.resolveSibling("en_us.json")));
        assertEquals("First", translation(assets.resolve("lang/en_us.json")));
        assertEquals("Premier", translation(assets.resolve("lang/fr_fr.json")));
    }

    private static String translation(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject().get("demo").getAsString();
    }

    @Test
    void preservesUnownedTranslationFilesOnGenerationAndRemoval() throws IOException {
        Files.createDirectories(output.getParent());
        String user = "{\"user.only\":\"Handwritten\"}";
        Files.writeString(output, user);
        var token = listeners.listen(CODE, lang -> lang.add("item.demo.name", "Generated"));
        assertTrue(reload().has("user.only"));
        assertEquals(user, Files.readString(output));
        listeners.unregister(token);
        reload();
        assertEquals(user, Files.readString(output));
    }

    @Test
    void preservesHandEditsToPreviouslyGeneratedTranslations() throws IOException {
        var token = listeners.listen(CODE, lang -> lang.add("item.demo.name", "Generated"));
        reload();
        String edited = "{\"item.demo.name\":\"User edit\"}";
        Files.writeString(output, edited);
        assertEquals("User edit", reload().get("item.demo.name").getAsString());
        listeners.unregister(token);
        reload();
        assertEquals(edited, Files.readString(output));
    }
}
